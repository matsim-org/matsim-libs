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

package org.matsim.analysis.pt.stats;

import jakarta.annotation.Nullable;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.matsim.core.utils.io.IOUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes and reads the PT stats files. The format is described in {@link org.matsim.analysis.pt.stats the package documentation}.
 */
public final class PtStatsCsv {

	public static final String CUSTOMER_STATS_FILE = "pt_customer_stats.csv";
	public static final String VEHICLE_STATS_FILE = "pt_vehicle_stats.csv";

	/** Written when the config has no run id, as in DRT. */
	static final String NO_RUN_ID = "NA";

	private static final String RUN_ID = "runId";
	private static final String ITERATION = "iteration";

	/** One line of a stats file. */
	public record Line<C extends Enum<C> & StatsColumn>(String runId, int iteration, StatsRow<C> stats) {
	}

	/**
	 * Writes one row per iteration to each file. The first write of an instance starts both files anew, header first, so
	 * that a restarted run does not append below the rows of an earlier run.
	 */
	public static final class Writer {
		private final String customerStatsFile;
		private final String vehicleStatsFile;
		private final CSVFormat format;
		private final String runId;
		private boolean started;

		public Writer(String customerStatsFile, String vehicleStatsFile, String delimiter, @Nullable String runId) {
			this.customerStatsFile = customerStatsFile;
			this.vehicleStatsFile = vehicleStatsFile;
			this.format = format(delimiter);
			this.runId = runId == null ? NO_RUN_ID : runId;
		}

		public void write(int iteration, PtStatsSummaries.Rows rows) {
			write(customerStatsFile, PtCustomerStats.class, iteration, rows.customerStats());
			write(vehicleStatsFile, PtVehicleStats.class, iteration, rows.vehicleStats());
			started = true;
		}

		private <C extends Enum<C> & StatsColumn> void write(String file, Class<C> type, int iteration, StatsRow<C> row) {
			// a printer whose format has a header writes it first
			CSVFormat fileFormat = started ? format : format.builder().setHeader(header(type)).get();
			try (CSVPrinter printer = fileFormat.print(started ? IOUtils.getAppendingBufferedWriter(file) : IOUtils.getBufferedWriter(file))) {
				printer.print(runId);
				printer.print(iteration);
				DecimalFormat number = numberFormat();
				for (C column : type.getEnumConstants()) {
					double value = row.get(column);
					// NaN and infinities in Java notation, so that they are read back
					printer.print(Double.isFinite(value) ? number.format(value) : Double.toString(value));
				}
				printer.println();
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	private PtStatsCsv() {
	}

	public static List<Line<PtCustomerStats>> readCustomerStats(Path file, String delimiter) {
		return read(file, delimiter, PtCustomerStats.class);
	}

	public static List<Line<PtVehicleStats>> readVehicleStats(Path file, String delimiter) {
		return read(file, delimiter, PtVehicleStats.class);
	}

	/** Fails if the header is not exactly the one this version writes, or a row has another number of cells. */
	private static <C extends Enum<C> & StatsColumn> List<Line<C>> read(Path file, String delimiter, Class<C> type) {
		CSVFormat headed = format(delimiter).builder().setHeader().setSkipHeaderRecord(true).get();
		try (CSVParser parser = headed.parse(IOUtils.getBufferedReader(file.toString()))) {
			if (!parser.getHeaderNames().equals(List.of(header(type)))) {
				throw new IllegalStateException(file + ": unexpected header " + parser.getHeaderNames() + ", expected "
					+ List.of(header(type)));
			}
			return parser.stream().map(record -> line(file, type, record)).toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static <C extends Enum<C> & StatsColumn> Line<C> line(Path file, Class<C> type, CSVRecord record) {
		if (!record.isConsistent()) {
			throw new IllegalStateException(file + ": row " + record.getRecordNumber() + " does not match the header: " + record.toList());
		}
		Map<C, Double> values = new EnumMap<>(type);
		for (C column : type.getEnumConstants()) {
			values.put(column, Double.parseDouble(record.get(column.header())));
		}
		return new Line<>(record.get(RUN_ID), Integer.parseInt(record.get(ITERATION)), StatsRow.of(type, values));
	}

	/** Quotes only cells that need it, such as a run id containing the delimiter; lines end in {@code \n}. */
	private static CSVFormat format(String delimiter) {
		return CSVFormat.DEFAULT.builder().setDelimiter(delimiter).setRecordSeparator('\n').get();
	}

	private static String[] header(Class<? extends StatsColumn> type) {
		List<String> cells = new ArrayList<>(List.of(RUN_ID, ITERATION));
		for (StatsColumn column : type.getEnumConstants()) {
			cells.add(column.header());
		}
		return cells.toArray(String[]::new);
	}

	/** At most two decimals, as in DRT; US notation, no grouping. */
	private static DecimalFormat numberFormat() {
		DecimalFormat format = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.US));
		format.setGroupingUsed(false);
		return format;
	}
}
