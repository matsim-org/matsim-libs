/**
 * PT counterparts of DRT's {@code drt_customer_stats} and {@code drt_vehicle_stats}: {@code pt_customer_stats.csv} and
 * {@code pt_vehicle_stats.csv} in the output directory, one row appended per iteration. Installed by default when transit is
 * simulated; {@code transit.writePtStats=false} switches it off. The {@code pt-stats} command in {@code contribs/application}
 * computes the same rows from a finished run's events.
 *
 * <h2>Format</h2>
 * <ul>
 * <li>Delimiter: {@code global.defaultDelimiter} (default {@code ;}). One header line, then one row per iteration.</li>
 * <li>First columns {@code runId} ({@code NA} without a run id) and {@code iteration}, then the columns of
 * {@link org.matsim.analysis.pt.stats.PtCustomerStats} or {@link org.matsim.analysis.pt.stats.PtVehicleStats} in enum
 * order. Each constant documents its calculation and how it compares with DRT.</li>
 * <li>Numbers with at most two decimals, US notation, no grouping; {@code NaN} where a mean has no values.</li>
 * <li>Read back with {@link org.matsim.analysis.pt.stats.PtStatsCsv#readCustomerStats} and
 * {@link org.matsim.analysis.pt.stats.PtStatsCsv#readVehicleStats}.</li>
 * </ul>
 *
 * <h2>Definitions</h2>
 * <ul>
 * <li>A <b>trip</b> runs from the first departure after a non-stage activity to the next non-stage activity. It is a
 * transit trip if the {@link org.matsim.core.router.AnalysisMainModeIdentifier} maps it to one of
 * {@code transit.transitModes}, the same rule as {@code modestats}. One transit trip corresponds to one DRT ride.</li>
 * <li>A <b>ride</b> is one stay in a transit vehicle, boarding to alighting. A chained departure
 * ({@code PersonContinuesInVehicleEvent}) continues the same ride.</li>
 * <li>Means are over completed trips. Stuck trips count only in {@code stuck}, {@code stuckRate}, {@code deniedBoardings}
 * and {@code deniedBoardingRate}.</li>
 * </ul>
 */
package org.matsim.analysis.pt.stats;
