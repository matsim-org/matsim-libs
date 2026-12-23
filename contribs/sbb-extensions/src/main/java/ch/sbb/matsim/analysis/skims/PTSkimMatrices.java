/* *********************************************************************** *
 * project: org.matsim.* 												   *
 *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2023 by the members listed in the COPYING,        *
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
package ch.sbb.matsim.analysis.skims;

import ch.sbb.matsim.analysis.skims.RooftopUtils.ODConnection;
import ch.sbb.matsim.routing.pt.raptor.RaptorParameters;
import ch.sbb.matsim.routing.pt.raptor.InitialStop;
import ch.sbb.matsim.routing.pt.raptor.RaptorRangeTree;
import ch.sbb.matsim.routing.pt.raptor.RaptorRoute;
import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptor;
import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptorCore.TravelInfo;
import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptorData;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.utils.geometry.CoordUtils;
import org.matsim.core.utils.misc.Counter;
import org.matsim.core.utils.misc.Time;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Calculates zone-to-zone matrices containing a number of performance indicators related to public transport.
 * <p>
 * Amongst the performance indicators are: - travel time (including access/egress time) - travel distance (measured from first departure to last arrival, without access/egress time) - access time -
 * egress time - perceived frequency - share of travel time within trains - share of travel distance within trains
 * <p>
 * The main idea to calculate the frequencies follows the rooftop-algorithm from Niek Guis (ca. 2015).
 * <p>
 * Idea of the algorithm for a single origin-destination (OD) pair: - Given a time window (e.g. 07:00 - 08:00), - find all possible (useful) connections between O and D - for each minute in the time
 * window, calculate the required adaption time to catch the next best connection (can be x minutes earlier or later) - average the minutely adaption times over the time window - based on the average
 * adaption time, the service frequency can be calculated
 * <p>
 * Idea of the algorithm for a full zone-to-zone matrix: - given n points per zone - for each point, find the possible stops to be used as departure or arrival stops. - for each zone-to-zone
 * combination, calculate the average adaption time to travel from each point to each other point in the destination zone. - this results in n x n average adaption travel times per zone-to-zone
 * combination. - average the n x n adaption times and store this value as the zone-to-zone adaption time.
 * <p>
 * A basic implementation for calculating the travel times between m zones would result in m^2 * n^2 pt route calculations, which could take a very long time. The actual algorithm makes use of
 * LeastCostPathTrees, reducing the computational effort down to the calculation of m*n LeastCostPathTrees. In addition, it supports running the calculation in parallel to reduce the time required to
 * compute one matrix.
 * <p>
 * If no connection can be found between two zones (can happen when there is no transit stop in a zone), the corresponding matrix cells contain the value "0" for the perceived frequency, and
 * "Infinity" for all other skim matrices.
 *
 * @author mrieser / SBB
 */
public class PTSkimMatrices {

    private PTSkimMatrices() {
    }

    /**
     * A departure time window for which one set of skim matrices is calculated.
     */
    public record TimeWindow(double minDepartureTime, double maxDepartureTime) {
    }

    /** How the least cost trees for the departure times of a window are calculated. */
    public enum TreeCalculation {
        /** one separate tree per departure time ({@link SwissRailRaptor#calcTree}), the original behaviour */
        SEPARATE_TREES,
        /**
         * one range tree per origin coordinate for all departure times ({@link SwissRailRaptor#calcTreeRange}), about ten
         * times faster. The trees start from the stops with the access walks of the coordinate, so the router also
         * chooses the start stop by its access, which separate trees (starting at all stops at the same time) do not;
         * the results therefore differ somewhat from {@link #SEPARATE_TREES}.
         */
        RANGE_TREE
    }

    public static <T> PTSkimMatrices.PtIndicators<T> calculateSkimMatrices(SwissRailRaptorData raptorData, Map<T, Coord[]> coordsPerZone, double minDepartureTime, double maxDepartureTime,
            double stepSize_seconds, RaptorParameters parameters, int numberOfThreads, BiPredicate<TransitLine, TransitRoute> trainDetector, CoordAggregator coordAggregator) {
        return calculateSkimMatrices(raptorData, coordsPerZone, List.of(new TimeWindow(minDepartureTime, maxDepartureTime)), stepSize_seconds, parameters, numberOfThreads,
                trainDetector, coordAggregator).get(0);
    }

    /**
     * Calculates one set of skim matrices per time window in a single pass. For every origin coordinate, the least cost
     * trees are calculated once per departure time and shared by all windows whose search range contains that departure
     * time, so overlapping (e.g. consecutive) windows do not route the same trees again. The results are the same as
     * calling {@link #calculateSkimMatrices(SwissRailRaptorData, Map, double, double, double, RaptorParameters, int, BiPredicate, CoordAggregator)}
     * once per window.
     *
     * @return the indicators in the order of {@code timeWindows}
     */
    public static <T> List<PtIndicators<T>> calculateSkimMatrices(SwissRailRaptorData raptorData, Map<T, Coord[]> coordsPerZone, List<TimeWindow> timeWindows,
            double stepSize_seconds, RaptorParameters parameters, int numberOfThreads, BiPredicate<TransitLine, TransitRoute> trainDetector, CoordAggregator coordAggregator) {
        return calculateSkimMatrices(raptorData, coordsPerZone, timeWindows, stepSize_seconds, parameters, numberOfThreads, trainDetector, coordAggregator,
                TreeCalculation.SEPARATE_TREES);
    }

    /**
     * As {@link #calculateSkimMatrices(SwissRailRaptorData, Map, List, double, RaptorParameters, int, BiPredicate, CoordAggregator)},
     * with a choice of how the least cost trees are calculated.
     */
    public static <T> List<PtIndicators<T>> calculateSkimMatrices(SwissRailRaptorData raptorData, Map<T, Coord[]> coordsPerZone, List<TimeWindow> timeWindows,
            double stepSize_seconds, RaptorParameters parameters, int numberOfThreads, BiPredicate<TransitLine, TransitRoute> trainDetector, CoordAggregator coordAggregator,
            TreeCalculation treeCalculation) {
        if (timeWindows.isEmpty()) {
            throw new IllegalArgumentException("at least one time window is required");
        }
        // prepare calculation
        Set<T> zoneIds = coordsPerZone.keySet();
        List<PtIndicators<T>> ptis = new ArrayList<>(timeWindows.size());
        for (int i = 0; i < timeWindows.size(); i++) {
            ptis.add(new PtIndicators<>(zoneIds));
        }
        Config config = ConfigUtils.createConfig();

        // do calculation
        ConcurrentLinkedQueue<T> originZones = new ConcurrentLinkedQueue<>(zoneIds);

        String label = "PT-FrequencyMatrix-" + timeWindows.stream()
                .map(w -> Time.writeTime(w.minDepartureTime()) + "-" + Time.writeTime(w.maxDepartureTime()))
                .collect(Collectors.joining(","));
        Counter counter = new Counter(label + " zone ", " / " + coordsPerZone.size());
        Thread[] threads = new Thread[numberOfThreads];
        for (int i = 0; i < numberOfThreads; i++) {
            SwissRailRaptor raptor = new SwissRailRaptor.Builder(raptorData, config).build();
            RowWorker<T> worker = new RowWorker<>(originZones, zoneIds, coordsPerZone, ptis, raptor, parameters, timeWindows, stepSize_seconds, counter, trainDetector, coordAggregator,
                    treeCalculation);
            threads[i] = new Thread(worker, label + "-" + i);
            threads[i].start();
        }

        // wait until all threads have finished
        for (Thread thread : threads) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
        }

        for (int i = 0; i < timeWindows.size(); i++) {
            normalize(ptis.get(i), zoneIds, timeWindows.get(i));
        }
        return ptis;
    }

    private static <T> void normalize(PtIndicators<T> pti, Set<T> zoneIds, TimeWindow window) {
        double minDepartureTime = window.minDepartureTime();
        double maxDepartureTime = window.maxDepartureTime();
        for (T fromZoneId : zoneIds) {
            for (T toZoneId : zoneIds) {
                float count = pti.dataCountMatrix.get(fromZoneId, toZoneId);
                if (count == 0) {
                    pti.adaptionTimeMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                    pti.frequencyMatrix.set(fromZoneId, toZoneId, 0);
                    pti.distanceMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                    pti.travelTimeMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                    pti.accessTimeMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                    pti.egressTimeMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                    pti.transferCountMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                    pti.transferWaitTimeMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                    pti.trainDistanceShareMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                    pti.trainTravelTimeShareMatrix.set(fromZoneId, toZoneId, Float.POSITIVE_INFINITY);
                } else {
                    float avgFactor = 1.0f / count;
                    float adaptionTime = pti.adaptionTimeMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    pti.distanceMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    pti.travelTimeMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    pti.accessTimeMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    pti.egressTimeMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    pti.trainDistanceShareMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    pti.trainTravelTimeShareMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    pti.transferCountMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    pti.transferWaitTimeMatrix.multiply(fromZoneId, toZoneId, avgFactor);
                    float frequency = (float) ((maxDepartureTime - minDepartureTime) / adaptionTime / 4.0);
                    pti.frequencyMatrix.set(fromZoneId, toZoneId, frequency);
                }
            }
        }

    }

    static class RowWorker<T> implements Runnable {

        private final ConcurrentLinkedQueue<T> originZones;
        private final Set<T> destinationZones;
        private final Map<T, Coord[]> coordsPerZone;
        private final List<PtIndicators<T>> ptis;
        private final SwissRailRaptor raptor;
        private final RaptorParameters parameters;
        private final List<TimeWindow> timeWindows;
        /** indices into timeWindows, sorted by the start of the searched departure times, see {@link #calcForRow} */
        private final int[] windowOrder;
        private final double stepSize;
        private final Counter counter;
        private final BiPredicate<TransitLine, TransitRoute> trainDetector;
		private final CoordAggregator coordAggregator;
		private final TreeCalculation treeCalculation;

		RowWorker(ConcurrentLinkedQueue<T> originZones, Set<T> destinationZones, Map<T, Coord[]> coordsPerZone, List<PtIndicators<T>> ptis, SwissRailRaptor raptor, RaptorParameters parameters,
				  List<TimeWindow> timeWindows, double stepSize, Counter counter, BiPredicate<TransitLine, TransitRoute> trainDetector, CoordAggregator coordAggregator,
				  TreeCalculation treeCalculation) {
            this.originZones = originZones;
            this.destinationZones = destinationZones;
            this.coordsPerZone = coordsPerZone;
            this.ptis = ptis;
            this.raptor = raptor;
            this.parameters = parameters;
            this.timeWindows = timeWindows;
            this.windowOrder = IntStream.range(0, timeWindows.size()).boxed()
                    .sorted(Comparator.comparingDouble(i -> firstTreeTime(timeWindows.get(i))))
                    .mapToInt(Integer::intValue).toArray();
            this.stepSize = stepSize;
            this.counter = counter;
            this.trainDetector = trainDetector;
			this.coordAggregator = coordAggregator;
			this.treeCalculation = treeCalculation;
        }

        private static Collection<TransitStopFacility> findStopCandidates(Coord coord, SwissRailRaptor raptor, RaptorParameters parameters) {
            Collection<TransitStopFacility> stops = raptor.getUnderlyingData().findNearbyStops(coord.getX(), coord.getY(), parameters.getSearchRadius());
            if (stops.isEmpty()) {
                TransitStopFacility nearest = raptor.getUnderlyingData().findNearestStop(coord.getX(), coord.getY());
                double nearestStopDistance = CoordUtils.calcEuclideanDistance(coord, nearest.getCoord());
                stops = raptor.getUnderlyingData().findNearbyStops(coord.getX(), coord.getY(), nearestStopDistance + parameters.getExtensionRadius());
            }
            return stops;
        }

        @Override
        public void run() {
            while (true) {
                T fromZoneId = this.originZones.poll();
                if (fromZoneId == null) {
                    return;
                }

                this.counter.incCounter();
                Coord[] fromCoords = this.coordsPerZone.get(fromZoneId);
                if (fromCoords != null) {
					for (OriginGroup group : groupByStops(coordAggregator.aggregateCoords(fromCoords))) {
						calcForRow(fromZoneId, group);
					}
                }
            }
        }

        /** An origin coordinate with its weight and the access times to its stop candidates. */
        private record Origin(double weight, Map<Id<TransitStopFacility>, Double> accessTimes) {
        }

        /** Origin coordinates with the same set of stop candidates: their trees are the same, as trees start at the stops without access times. */
        private record OriginGroup(Collection<TransitStopFacility> fromStops, List<Origin> origins) {
        }

        /** Groups the coordinates by their set of stop candidates, in the order in which the sets first occur. */
        private List<OriginGroup> groupByStops(List<CalculateSkimMatrices.WeightedCoord> coords) {
            double walkSpeed = this.parameters.getBeelineWalkSpeed();
            Map<Set<Id<TransitStopFacility>>, OriginGroup> groups = new LinkedHashMap<>();
            for (CalculateSkimMatrices.WeightedCoord weightedCoord : coords) {
                Coord coord = weightedCoord.coord();
                Collection<TransitStopFacility> stops = findStopCandidates(coord, this.raptor, this.parameters);
                Map<Id<TransitStopFacility>, Double> accessTimes = new HashMap<>();
                for (TransitStopFacility stop : stops) {
                    double distance = CoordUtils.calcEuclideanDistance(coord, stop.getCoord());
                    accessTimes.put(stop.getId(), distance / walkSpeed);
                }
                groups.computeIfAbsent(Set.copyOf(accessTimes.keySet()), k -> new OriginGroup(stops, new ArrayList<>()))
                        .origins().add(new Origin(weightedCoord.weight(), accessTimes));
            }
            return new ArrayList<>(groups.values());
        }

        private void calcForRow(T fromZoneId, OriginGroup group) {
            if (this.treeCalculation == TreeCalculation.RANGE_TREE) {
                calcForRowWithRangeTree(fromZoneId, group);
                return;
            }
            Collection<TransitStopFacility> fromStops = group.fromStops();

            // Trees by departure time, shared by all windows that search this departure time. The windows are handled in
            // the order of their first searched departure time, and trees no later window needs are dropped, so that only
            // the trees of overlapping windows are held at the same time.
            TreeMap<Double, Map<Id<TransitStopFacility>, TravelInfo>> treesByTime = new TreeMap<>();
            for (int k = 0; k < this.windowOrder.length; k++) {
                int w = this.windowOrder[k];
                TimeWindow window = this.timeWindows.get(w);
                List<Map<Id<TransitStopFacility>, TravelInfo>> trees = new ArrayList<>();
                double timeWindow = window.maxDepartureTime() - window.minDepartureTime();
                double endTime = window.maxDepartureTime() + timeWindow;
                for (double time = window.minDepartureTime() - timeWindow; time < endTime; time += this.stepSize) {
                    trees.add(treesByTime.computeIfAbsent(time, t -> this.raptor.calcTree(fromStops, t, this.parameters, null)));
                }

                for (Origin origin : group.origins()) {
                    for (T toZoneId : this.destinationZones) {
                        Coord[] toCoords = this.coordsPerZone.get(toZoneId);
                        if (toCoords != null) {
                            for (Coord toCoord : toCoords) {
                                calcForOD(this.ptis.get(w), window.minDepartureTime(), window.maxDepartureTime(), fromZoneId, toZoneId, toCoord, origin.accessTimes(),
                                        egressTimes -> buildODConnections(trees, origin.accessTimes(), egressTimes), (float) origin.weight());
                            }
                        }
                    }
                }

                if (k + 1 < this.windowOrder.length) {
                    double nextFirstTreeTime = firstTreeTime(this.timeWindows.get(this.windowOrder[k + 1]));
                    treesByTime.headMap(nextFirstTreeTime, false).clear();
                }
            }
        }

        /**
         * As {@link #calcForRow}, but with one range tree per origin for the departure times of all windows. A connection
         * to an egress stop is only listed again when it changes from one departure time to the next (repetitions are
         * dropped by {@link RooftopUtils#sortAndFilterConnections} anyway).
         */
        private void calcForRowWithRangeTree(T fromZoneId, OriginGroup group) {
            List<double[]> timesPerWindow = new ArrayList<>(this.timeWindows.size());
            TreeSet<Double> allTimes = new TreeSet<>();
            for (TimeWindow window : this.timeWindows) {
                List<Double> times = new ArrayList<>();
                double timeWindow = window.maxDepartureTime() - window.minDepartureTime();
                double endTime = window.maxDepartureTime() + timeWindow;
                for (double time = window.minDepartureTime() - timeWindow; time < endTime; time += this.stepSize) {
                    times.add(time);
                }
                allTimes.addAll(times);
                timesPerWindow.add(times.stream().mapToDouble(Double::doubleValue).toArray());
            }
            double[] departureTimes = allTimes.stream().mapToDouble(Double::doubleValue).toArray();
            double walkCostPerSecond = -this.parameters.getMarginalUtilityOfTravelTime_utl_s(TransportMode.walk);
            double walkSpeed = this.parameters.getBeelineWalkSpeed();

            for (Origin origin : group.origins()) {
                // One tree per origin with its access times: the trees do not see the stops' access times otherwise, and
                // unlike separate trees per departure time, a range tree keeps a tie between start stops for all earlier
                // departure times, so the rooftop algorithm could not choose the start stop with the shorter access.
                List<InitialStop> accessStops = new ArrayList<>();
                for (TransitStopFacility stop : group.fromStops()) {
                    double accessTime = origin.accessTimes().get(stop.getId());
                    accessStops.add(new InitialStop(stop, accessTime * walkCostPerSecond, accessTime, accessTime * walkSpeed, TransportMode.walk));
                }
                RaptorRangeTree rangeTree = this.raptor.calcTreeRangeFromAccessStops(accessStops, departureTimes, this.parameters, null);
                for (int w = 0; w < this.timeWindows.size(); w++) {
                    TimeWindow window = this.timeWindows.get(w);
                    double[] times = timesPerWindow.get(w);
                    int[] indices = new int[times.length];
                    for (int i = 0; i < times.length; i++) {
                        indices[i] = Arrays.binarySearch(departureTimes, times[i]);
                    }
                    for (T toZoneId : this.destinationZones) {
                        Coord[] toCoords = this.coordsPerZone.get(toZoneId);
                        if (toCoords != null) {
                            for (Coord toCoord : toCoords) {
                                calcForOD(this.ptis.get(w), window.minDepartureTime(), window.maxDepartureTime(), fromZoneId, toZoneId, toCoord, origin.accessTimes(),
                                        egressTimes -> buildODConnections(rangeTree, indices, origin.accessTimes(), egressTimes), (float) origin.weight());
                            }
                        }
                    }
                }
            }
        }

        private List<ODConnection> buildODConnections(RaptorRangeTree rangeTree, int[] departureIndices, Map<Id<TransitStopFacility>, Double> accessTimes,
                Map<TransitStopFacility, Double> egressTimes) {
            List<ODConnection> connections = new ArrayList<>();
            int[] lastConnection = new int[egressTimes.size()];
            Arrays.fill(lastConnection, -1);
            for (int departureIndex : departureIndices) {
                int e = 0;
                for (Map.Entry<TransitStopFacility, Double> egressEntry : egressTimes.entrySet()) {
                    int connection = rangeTree.getConnectionId(egressEntry.getKey(), departureIndex);
                    if (connection >= 0 && connection != lastConnection[e]) {
                        lastConnection[e] = connection;
                        TravelInfo info = rangeTree.getTravelInfo(egressEntry.getKey(), departureIndex);
                        if (!info.isWalkOnly) {
                            Double accessTime = accessTimes.get(info.departureStop);
                            connections.add(new ODConnection(info.ptDepartureTime, info.ptTravelTime, accessTime, egressEntry.getValue(), info.transferCount, info));
                        }
                    }
                    e++;
                }
            }
            return connections;
        }

        /** The first departure time searched for a window: the rooftop algorithm also needs connections before and after the window. */
        private static double firstTreeTime(TimeWindow window) {
            return window.minDepartureTime() - (window.maxDepartureTime() - window.minDepartureTime());
        }

        private void calcForOD(PtIndicators<T> pti, double minDepartureTime, double maxDepartureTime, T fromZoneId, T toZoneId, Coord toCoord, Map<Id<TransitStopFacility>, Double> accessTimes,
                java.util.function.Function<Map<TransitStopFacility, Double>, List<ODConnection>> connectionBuilder, float fromCoordWeight) {
            double walkSpeed = this.parameters.getBeelineWalkSpeed();

            Collection<TransitStopFacility> toStops = findStopCandidates(toCoord, this.raptor, this.parameters);
            // ordered like the former HashMap by stop id, so that the order of the connections stays the same
            Map<Id<TransitStopFacility>, TransitStopFacility> stopsById = new HashMap<>();
            for (TransitStopFacility stop : toStops) {
                stopsById.put(stop.getId(), stop);
            }
            Map<TransitStopFacility, Double> egressTimes = new LinkedHashMap<>();
            for (TransitStopFacility stop : stopsById.values()) {
                double distance = CoordUtils.calcEuclideanDistance(stop.getCoord(), toCoord);
                egressTimes.put(stop, distance / walkSpeed);
            }

            List<ODConnection> connections = connectionBuilder.apply(egressTimes);
            if (connections.isEmpty()) {
                return;
            }

            connections = RooftopUtils.sortAndFilterConnections(connections, maxDepartureTime);

            double avgAdaptionTime = RooftopUtils.calcAverageAdaptionTime(connections, minDepartureTime, maxDepartureTime);

            pti.adaptionTimeMatrix.add(fromZoneId, toZoneId, (float) avgAdaptionTime);

            Map<ODConnection, Double> connectionShares = RooftopUtils.calcConnectionShares(connections, minDepartureTime, maxDepartureTime);

            float accessTime = 0;
            float egressTime = 0;
            float transferCount = 0;
            float travelTime = 0;
            float transferWaitTime = 0;

            double totalDistance = 0;
            double trainDistance = 0;
            double totalInVehTime = 0;
            double trainInVehTime = 0;

            for (Map.Entry<ODConnection, Double> e : connectionShares.entrySet()) {
                ODConnection connection = e.getKey();
                double share = e.getValue();

                accessTime += share * accessTimes.get(connection.travelInfo.departureStop).floatValue();
                egressTime += share * (float) connection.egressTime;
                transferCount += share * (float) connection.transferCount;
                travelTime += share * (float) connection.totalTravelTime();

                double connTotalDistance = 0;
                double connTrainDistance = 0;
                double connTotalInVehTime = 0;
                double connTrainInVehTime = 0;

                RaptorRoute route = connection.travelInfo.getRaptorRoute();
                for (RaptorRoute.RoutePart part : route.getParts()) {
                    if (part.line != null) {
                        // it's a non-transfer part, an actual pt stage

                        boolean isTrain = this.trainDetector.test(part.line, part.route);
                        double inVehicleTime = part.arrivalTime - part.boardingTime;

                        connTotalDistance += part.distance;
                        connTotalInVehTime += inVehicleTime;

                        if (isTrain) {
                            connTrainDistance += part.distance;
                            connTrainInVehTime += inVehicleTime;
                        }
                    }
                }

                totalDistance += share * connTotalDistance;
                trainDistance += share * connTrainDistance;
                totalInVehTime += share * connTotalInVehTime;
                double connTransferWaitTime = connection.travelInfo.ptTravelTime - connTotalInVehTime;
                transferWaitTime += share * connTransferWaitTime;
                trainInVehTime += share * connTrainInVehTime;
            }

            float trainShareByTravelTime = (float) (trainInVehTime / totalInVehTime);
            float trainShareByDistance = (float) (trainDistance / totalDistance);

            pti.accessTimeMatrix.add(fromZoneId, toZoneId, accessTime*fromCoordWeight);
            pti.egressTimeMatrix.add(fromZoneId, toZoneId, egressTime*fromCoordWeight);
            pti.transferCountMatrix.add(fromZoneId, toZoneId, transferCount*fromCoordWeight);
            pti.travelTimeMatrix.add(fromZoneId, toZoneId, travelTime*fromCoordWeight);
            pti.distanceMatrix.add(fromZoneId, toZoneId, (float) totalDistance*fromCoordWeight);
            pti.trainDistanceShareMatrix.add(fromZoneId, toZoneId, trainShareByDistance*fromCoordWeight);
            pti.trainTravelTimeShareMatrix.add(fromZoneId, toZoneId, trainShareByTravelTime*fromCoordWeight);
            pti.transferWaitTimeMatrix.add(fromZoneId, toZoneId, transferWaitTime*fromCoordWeight);

            pti.dataCountMatrix.add(fromZoneId, toZoneId, fromCoordWeight);
        }

        private List<ODConnection> buildODConnections(List<Map<Id<TransitStopFacility>, TravelInfo>> trees, Map<Id<TransitStopFacility>, Double> accessTimes,
                Map<TransitStopFacility, Double> egressTimes) {
            List<ODConnection> connections = new ArrayList<>();

            for (Map<Id<TransitStopFacility>, TravelInfo> tree : trees) {
                for (Map.Entry<TransitStopFacility, Double> egressEntry : egressTimes.entrySet()) {
                    Id<TransitStopFacility> egressStopId = egressEntry.getKey().getId();
                    Double egressTime = egressEntry.getValue();
                    TravelInfo info = tree.get(egressStopId);
                    if (info != null && !info.isWalkOnly) {
                        Double accessTime = accessTimes.get(info.departureStop);
                        ODConnection connection = new ODConnection(info.ptDepartureTime, info.ptTravelTime, accessTime, egressTime, info.transferCount, info);
                        connections.add(connection);
                    }
                }
            }

            return connections;
        }
    }

    public static class PtIndicators<T> {

        public final FloatMatrix<T> adaptionTimeMatrix;
        public final FloatMatrix<T> frequencyMatrix;
        public final FloatMatrix<T> distanceMatrix;
        public final FloatMatrix<T> travelTimeMatrix;
        public final FloatMatrix<T> accessTimeMatrix;
        public final FloatMatrix<T> egressTimeMatrix;
        public final FloatMatrix<T> transferCountMatrix;
        public final FloatMatrix<T> trainTravelTimeShareMatrix;
        public final FloatMatrix<T> trainDistanceShareMatrix;
        public final FloatMatrix<T> transferWaitTimeMatrix;
        public final FloatMatrix<T> dataCountMatrix; // how many values/routes were taken into account to calculate the averages

        PtIndicators(Set<T> zones) {
            this.adaptionTimeMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.frequencyMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.distanceMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.travelTimeMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.accessTimeMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.egressTimeMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.transferCountMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.dataCountMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.trainTravelTimeShareMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.trainDistanceShareMatrix = FloatMatrix.createFloatMatrix(zones, 0);
            this.transferWaitTimeMatrix = FloatMatrix.createFloatMatrix(zones, 0);
        }

        public Map<String, FloatMatrix<T>> getMatrices() {
            Map<String, FloatMatrix<T>> map = new LinkedHashMap<>();
            map.put("adaptionTimeMatrix", adaptionTimeMatrix);
            map.put("frequencyMatrix", frequencyMatrix);
            map.put("distanceMatrix", distanceMatrix);
            map.put("travelTimeMatrix", travelTimeMatrix);
            map.put("accessTimeMatrix", accessTimeMatrix);
            map.put("egressTimeMatrix", egressTimeMatrix);
            map.put("transferCountMatrix", transferCountMatrix);
            map.put("trainTravelTimeShareMatrix", trainTravelTimeShareMatrix);
            map.put("trainDistanceShareMatrix", trainDistanceShareMatrix);
            map.put("transferWaitTimeMatrix", transferWaitTimeMatrix);
            map.put("dataCountMatrix", dataCountMatrix);
            return map;
        }

    }

	public interface CoordAggregator{
		default List<CalculateSkimMatrices.WeightedCoord> aggregateCoords(Coord[] coords){
			return Arrays.stream(coords).map(coord -> new CalculateSkimMatrices.WeightedCoord(coord,1.0)).collect(Collectors.toList());
		}
	}

}
