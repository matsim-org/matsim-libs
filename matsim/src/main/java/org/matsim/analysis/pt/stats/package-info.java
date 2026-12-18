/**
 * PT counterparts of DRT's {@code drt_customer_stats} and {@code drt_vehicle_stats}: {@code pt_customer_stats.csv} and
 * {@code pt_vehicle_stats.csv} in the output directory, one row appended per iteration.
 *
 * <h2>Format</h2>
 * <ul>
 * <li>Delimiter: {@code global.defaultDelimiter} (default {@code ;}). One header line, then one row per iteration.</li>
 * <li>First columns {@code runId} ({@code NA} without a run id) and {@code iteration}, then the columns of
 * {@link org.matsim.analysis.pt.stats.PtCustomerStats} or {@link org.matsim.analysis.pt.stats.PtVehicleStats} in enum
 * order. Each constant documents its calculation.</li>
 * <li>Numbers with at most two decimals, US notation, no grouping; {@code NaN} where a mean has no values.</li>
 * <li>Read back with {@link org.matsim.analysis.pt.stats.PtStatsCsv#readCustomerStats} and
 * {@link org.matsim.analysis.pt.stats.PtStatsCsv#readVehicleStats}.</li>
 * </ul>
 *
 * <h2>Definitions</h2>
 * <ul>
 * <li>A <b>trip</b> runs from the first departure after a non-stage activity to the next non-stage activity. It is a
 * transit trip if the {@link org.matsim.core.router.AnalysisMainModeIdentifier} maps it to one of
 * {@code transit.transitModes}, the same rule as {@code modestats}. One transit trip corresponds to one DRT ride.
 * Trips routed as pt that only walk are walk trips.
 * <ul>
 * <li><b>Intermodal trips:</b> depending on the identifier's hierarchy, a DRT feeder plus PT trip lands in PT or in DRT.
 * If it lands in PT, {@code totalTravelTime_mean} includes the DRT part, while {@code distance_m_mean} and the wait columns
 * cover only the PT rides.</li>
 * <li><b>Stuck agents:</b> the main mode of a stuck trip is identified from its partial trip. An agent stuck on the access
 * walk counts as a walk trip and does not appear in {@code stuck}.</li>
 * <li><b>Two identifiers:</b> the in-run listener uses the bound identifier; the {@code pt-stats} command always uses
 * {@code DefaultAnalysisMainModeIdentifier}. With a custom identifier, the two can classify trips differently and give
 * different customer rows.</li>
 * </ul></li>
 * <li>A <b>ride</b> is one stay in a transit vehicle, boarding to alighting. A chained departure
 * ({@code PersonContinuesInVehicleEvent}) continues the same ride.</li>
 * <li>Means are over completed trips. Stuck trips count only in {@code stuck}, {@code stuckRate}, {@code deniedBoardings}
 * and {@code deniedBoardingRate}.</li>
 * <li><b>Denied boardings</b> exist as events only with {@code vspExperimental.isGeneratingBoardingDeniedEvent=true}
 * (default false). Without it {@code deniedBoardings} and {@code deniedBoardingRate} are NaN, not 0, and a warning is
 * logged. The {@code pt-stats} command reads the flag from the run's config.</li>
 * <li><b>Fare</b> is the negated sum of {@code PersonMoneyEvent} amounts whose transaction partner is in
 * {@code transit.farePartners}, refunds included. Empty (default) means the transit modes. The vsp pt fare module charges
 * under its configured partner but refunds under {@code pt}, so configure both, e.g. {@code Deutschlandtarif,pt}.</li>
 * <li>A <b>departure still running</b> when the iteration ends (typically at {@code qsim.endTime}) has no driver arrival.
 * It is closed at the last time its vehicle was observed (driver start, link enter, stop arrival or departure), so
 * {@code totalServiceDuration} and {@code totalRevenueDuration} are finite and include it up to that time. Such scheduled
 * departures are counted in {@code unfinishedDepartures} and logged once per iteration.</li>
 * <li><b>Vehicles vs. DRT.</b> With schedules imported from GTFS there is usually one vehicle per departure. Then
 * {@code vehicles} ~ {@code departures}, {@code totalServiceDuration} ~ {@code totalRevenueDuration}, and the per-vehicle
 * averages reflect the schedule import, not operations (OpenBerlin v6.4 10%: vehicles = departures = 78,106).
 * {@code l_det} compares with DRT as vehicle-km per direct passenger-km; for a fixed line the vehicle-km are set by the
 * schedule, so it falls as demand grows. {@code loadFactor} counts seats plus standing room. Transit vehicle capacities
 * are usually not scaled to the population sample, so in a 10 % sample {@code loadFactor} (and seat distance relative to
 * passenger distance) reads about 1/sample of the real value (OpenBerlin 10 %: 0.01).</li>
 * <li><b>Punctuality.</b> {@code arrivalDelay_mean} and {@code departureDelay_mean} are signed, early and late cancel out.
 * Use {@code arrivalDelay_shareAbove60s}, {@code arrivalDelay_shareAbove180s} and {@code arrivalDelay_positiveMean}
 * for punctuality; departures are held to the schedule, so there is no such variant for them.</li>
 * <li>The <b>direct distance</b> ({@code directDistance_m_mean}, and {@code l_det} from it) routes one fastest car path
 * per distinct (from link, to link, travel time bin), on {@code global.numberOfThreads} threads. It dominates the cost on
 * large scenarios, so by default only the last iteration routes it ({@code transit.ptStatsDirectDistance}: {@code never},
 * {@code lastIteration}, {@code everyIteration}). In other iterations nothing is routed and both columns are NaN; all
 * other columns are the same either way.</li>
 * <li>Columns named as in the DRT files mean the same, with one exception: PT {@code wait_*} is the wait at the stop only
 * (from {@code AgentWaitingForPtEvent} to boarding), DRT {@code wait_*} runs from the request. PT agents learn to time
 * their departure to the timetable, which hides the wait for the next vehicle. For a fair comparison with DRT, the PT
 * counterpart of {@code wait_average} is {@code wait_average + scheduleDelay_mean}; {@code scheduleDelay_mean} is half the
 * scheduled headway of the first boarded line at the first boarding stop, see
 * {@link org.matsim.analysis.pt.stats.PtCustomerStats#SCHEDULE_DELAY_MEAN}.</li>
 * </ul>
 *
 * <p>Installed by default when transit is simulated; {@code transit.writePtStats=false} switches it off. The
 * {@code pt-stats} command in {@code contribs/application} computes the same rows from a finished run's events; it routes the direct distance with
 * {@code --direct-distance} (default off), whatever {@code transit.ptStatsDirectDistance} the run used. The command always classifies trips with {@code DefaultAnalysisMainModeIdentifier},
 * not the bound one, see "Two identifiers" above.</p>
 */
package org.matsim.analysis.pt.stats;
