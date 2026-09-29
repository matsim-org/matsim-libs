# DRT

This extension provides the demand-responsive transport service functionality in MATSim.
It uses the DVRP contrib to implement DRT as a on-demand transport service, i.e. DRT requests are submitted in an online manner. 
The main difference to the taxi contrib is that rides can be shared (e.g. shared taxis or minibuses) and occupied vehicles can be diverted from the current destination to pick up new passengers on the way (taxi allowed diversion for empty vehicles only).

### Restricting service-quality probes to accessibility pairs

Accessibility can export the directed pairs it queries using
`accConfig.setWriteDrtStopPairs(true)`. The resulting `drt_stop_pairs_queried.csv`
contains `accessStopId;accessLinkId;egressStopId;egressLinkId;queryCount`.
Door-to-door services leave the stop IDs empty and record the selected pickup and
drop-off network links. Repeated queries are counted in one row per pair.

For door-to-door DRT, configure the simulation probe with:

```java
probeParams.setServiceQualityProbeSpatialResolution(
    DrtServiceQualityProbeParams.SpatialResolution.LINK_TO_LINK);
probeParams.setServiceQualityProbeStopPairInputFiles("path/to/drt_stop_pairs_queried.csv");
probeParams.setWriteServiceQualityProbes(true);
probeParams.setServiceQualityProbeTimes("28800");
```

`LINK_TO_LINK` requires at least one pair file. Multiple comma-separated files are
combined, duplicate directed pairs are removed, and same-link pairs are skipped.
Links must exist in the DRT mode's network. The input delimiter must match the
simulation's global delimiter (accessibility exports use semicolons).

Link probe output contains `originLink` and `destinationLink`, alongside the same
time, travel duration, distance, and detour metrics as stop probe output.
`CsvServiceQualityDrtEstimator` reads this output directly without named stops;
its existing constructors remain usable with the door-to-door mode's empty stop
network. The estimator also continues to read legacy stop-based output.
`STOP_TO_STOP` remains the default for stop-based services.

To continue probing valid pairs when some exported links are absent from the DRT
network, explicitly enable:

```java
probeParams.setServiceQualityProbeSkipInvalidLinkPairs(true);
```

This setting applies only to `LINK_TO_LINK` and defaults to `false` (strict
validation). It skips rows with unknown links, warns once per missing link across
all files with the first affected pair and CSV record, and logs totals for unique
valid pairs, skipped input rows, and unique missing links. Blank IDs, malformed
files, and inputs with no valid non-identical pairs still fail.

Skipped pairs have no probe estimates. The CSV estimator still fails if
accessibility requests one of those pairs; this option does not correct mismatched
networks or provide fallback estimates.
