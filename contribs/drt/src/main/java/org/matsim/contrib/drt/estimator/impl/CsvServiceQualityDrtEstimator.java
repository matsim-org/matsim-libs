/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

package org.matsim.contrib.drt.estimator.impl;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.estimator.DrtEstimator;
import org.matsim.contrib.drt.routing.DrtRoute;
import org.matsim.contrib.drt.routing.DrtStopFacility;
import org.matsim.contrib.drt.routing.DrtStopNetwork;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.core.utils.misc.OptionalTime;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Looks up DRT wait and ride-time estimates from stop-to-stop or link-to-link service quality probe output.
 * <p>
 * <b>Rejected requests:</b> a probe row where {@code waitTime}, {@code rideTimeWithDetour} and {@code rideDistanceWithDetour}
 * are all NaN means the probe found no feasible insertion. Such a row is returned as an {@link Estimate} with NaN
 * ride distance, ride time and waiting time and {@code rejectionRate == 1}. Callers must handle this, e.g. the DRT
 * accessibility calculator falls back to direct walk. Do not feed these estimates unchecked into a DRT simulation
 * (leg estimate attributes, scoring). Rows where only some of these values are NaN are treated as invalid and throw.
 */
public class CsvServiceQualityDrtEstimator implements DrtEstimator {
	private static final Logger LOG = LogManager.getLogger(CsvServiceQualityDrtEstimator.class);
	private static final char DEFAULT_DELIMITER = ';';

	private final Map<LinkPair, NavigableMap<Double, ServiceQuality>> estimates = new HashMap<>();
	private final Map<Id<DrtStopFacility>, Id<Link>> linkByStopId = new HashMap<>();

	record LinkPair(Id<Link> originLink, Id<Link> destinationLink) {
	}

	record ServiceQuality(double waitTime, double directRideTime, double rideTimeWithDetour, double rideDistanceWithDetour) {
	}

	public CsvServiceQualityDrtEstimator(String csvFile, DrtStopNetwork stopNetwork) {
		this(csvFile, stopNetwork, DEFAULT_DELIMITER);
	}

	public CsvServiceQualityDrtEstimator(String csvFile, DrtStopNetwork stopNetwork, char delimiter) {
		for (DrtStopFacility stop : stopNetwork.getDrtStops().values()) {
			linkByStopId.put(stop.getId(), stop.getLinkId());
		}
		read(csvFile, delimiter);
	}

	@Override
	public boolean requiresDirectTripRouting() {
		return false;
	}

	@Override
	public Estimate estimate(DrtRoute route, OptionalTime departureTime) {
		LinkPair linkPair = new LinkPair(route.getStartLinkId(), route.getEndLinkId());
		NavigableMap<Double, ServiceQuality> byTime = estimates.get(linkPair);
		if (byTime == null || byTime.isEmpty()) {
			throw new IllegalArgumentException("No DRT service quality estimate for link pair "
				+ route.getStartLinkId() + " -> " + route.getEndLinkId());
		}

		double time = departureTime.isDefined() ? departureTime.seconds() : byTime.firstKey();
		ServiceQuality serviceQuality = nearest(byTime, time);
		if (Double.isNaN(serviceQuality.waitTime) && Double.isNaN(serviceQuality.rideTimeWithDetour)
			&& Double.isNaN(serviceQuality.rideDistanceWithDetour)) {
			return new Estimate(Double.NaN, Double.NaN, Double.NaN, 1);
		}
		if (!Double.isFinite(serviceQuality.waitTime) || !Double.isFinite(serviceQuality.rideTimeWithDetour)
			|| !Double.isFinite(serviceQuality.rideDistanceWithDetour)) {
			throw new IllegalStateException("DRT service quality estimate is not finite for link pair "
				+ route.getStartLinkId() + " -> " + route.getEndLinkId() + " around time " + time);
		}

		return new Estimate(serviceQuality.rideDistanceWithDetour, serviceQuality.rideTimeWithDetour, serviceQuality.waitTime, 0);
	}

	private void read(String csvFile, char delimiter) {
		CSVFormat format = CSVFormat.DEFAULT.builder()
			.setDelimiter(delimiter)
			.setHeader()
			.setSkipHeaderRecord(true)
			.build();
		try (CSVParser parser = new CSVParser(IOUtils.getBufferedReader(csvFile), format)) {
			boolean hasOriginLink = parser.getHeaderMap().containsKey("originLink");
			boolean hasDestinationLink = parser.getHeaderMap().containsKey("destinationLink");
			if (hasOriginLink != hasDestinationLink) {
				throw new IllegalArgumentException("Probe CSV must contain both originLink and destinationLink columns");
			}
			long rows = 0;
			long rejectedRows = 0;
			for (CSVRecord record : parser) {
				double time = Double.parseDouble(record.get("time"));
				Id<Link> originLink;
				Id<Link> destinationLink;
				if (hasOriginLink) {
					if (record.get("originLink").isBlank() || record.get("destinationLink").isBlank()) {
						throw new IllegalArgumentException("Probe CSV link IDs must not be blank");
					}
					originLink = Id.createLinkId(record.get("originLink"));
					destinationLink = Id.createLinkId(record.get("destinationLink"));
				} else {
					Id<DrtStopFacility> originStop = Id.create(record.get("originStop"), DrtStopFacility.class);
					Id<DrtStopFacility> destinationStop = Id.create(record.get("destinationStop"), DrtStopFacility.class);
					originLink = linkByStopId.get(originStop);
					destinationLink = linkByStopId.get(destinationStop);
					if (originLink == null || destinationLink == null) {
						throw new IllegalArgumentException("Cannot map probe stop ids to DRT stop links: originStop=" + originStop
							+ ", destinationStop=" + destinationStop);
					}
				}
				ServiceQuality serviceQuality = new ServiceQuality(
					Double.parseDouble(record.get("waitTime")),
					Double.parseDouble(record.get("directRideTime")),
					Double.parseDouble(record.get("rideTimeWithDetour")),
					Double.parseDouble(record.get("rideDistanceWithDetour")));
				estimates.computeIfAbsent(new LinkPair(originLink, destinationLink), _ -> new TreeMap<>())
					.put(time, serviceQuality);
				rows++;
				if (Double.isNaN(serviceQuality.waitTime) && Double.isNaN(serviceQuality.rideTimeWithDetour)
					&& Double.isNaN(serviceQuality.rideDistanceWithDetour)) {
					rejectedRows++;
				}
			}
			LOG.info("Read {} DRT service quality rows for {} link pairs from {}; {} rows ({} %) are rejected probe requests (all NaN).",
				rows, estimates.size(), csvFile, rejectedRows, rows == 0 ? "0.0" : String.format("%.1f", 100.0 * rejectedRows / rows));
		} catch (IOException e) {
			throw new RuntimeException("Failed to read DRT service quality estimates from " + csvFile, e);
		}
	}

	private static ServiceQuality nearest(NavigableMap<Double, ServiceQuality> byTime, double time) {
		Map.Entry<Double, ServiceQuality> floor = byTime.floorEntry(time);
		Map.Entry<Double, ServiceQuality> ceiling = byTime.ceilingEntry(time);
		if (floor == null) {
			return ceiling.getValue();
		}
		if (ceiling == null) {
			return floor.getValue();
		}
		return time - floor.getKey() <= ceiling.getKey() - time ? floor.getValue() : ceiling.getValue();
	}
}
