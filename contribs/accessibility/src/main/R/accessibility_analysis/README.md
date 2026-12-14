# Person-based accessibility analysis (Berlin, car-free city center)

R scripts that turn the cluster results of `RunPersonBasedAccBerlin` into tables, maps and
plots: per-person accessibility in the base and the policy (car-free / LEZ) scenario, and
the change between them, by income group, district and inside vs outside the LEZ.

## Files

| File | What it does |
|---|---|
| `analysis.R` | Analysis of one or more single opportunity types (POIs such as the city center, universities, job centers, or the MATSim facility types). Writes per-person tables and the single-POI plots. |
| `combined_accessibility_analysis.Rmd` | Combines the 12 MATSim facility types into one duration-weighted "everyday facilities" accessibility, compares it with the city center, and builds the paper figures (incl. the one-page figure). |
| `utils/person_map_utils.R` | Helper functions for person maps: interactive exploration (`view_persons()`), zoomed-in study-area maps, Berlin map with study areas outlined. For `shape_by = "economic_status"`, set `persons_attr_file` to the run's `output_persons.csv(.gz/.zst)` in your script first. |
| `deprecated/` | Older scripts (monetary-cost and policy-run comparisons), not used for the paper. |

## Order of use

1. **`analysis.R`** for the city center (and any other single POI you need).
2. **`combined_accessibility_analysis.Rmd`**, which reads the city center results written in step 1.

The Rmd reads the facility results itself; it does not need `analysis.R` for those.

## `analysis.R`

**Settings (top of the file)**

- `base_dir`, `input_dir`, `run_dirs`: cluster results folder of the run, with `base/` and
  `policy/` subfolders and one folder per opportunity inside.
- `opportunities`: which opportunity types to analyse, e.g. `c("citycenter")`. The whole
  analysis runs once per entry.
- `use_matsim_facilities`: `TRUE` analyses the 12 MATSim facility types of the
  `2026-11-23b-matsim-facs` run instead.
- `berlin_only`: keep only persons whose home is inside Berlin.

**What it does, per opportunity**

1. Reads the `pbAcc_<mode>_<scenario>_rawSum.csv` files (walk, PT, car base, car policy).
   Policy PT and walk reuse base (they are unchanged by the policy).
2. Keeps Berlin residents, adds district and Within / Outside LEZ (S-Bahn ring), groups
   income into nine brackets.
3. Computes log-sum accessibility per mode and multimodal (`log(walk + PT + car)`), for
   base and policy, and the change `policy − base` (`car_delta`, `mm_delta`).
4. Writes `acc.csv` (one row per person) and summary tables, and makes the single-POI
   plots: box plots by income / LEZ / district, bar plot of median accessibility, person
   maps of the change, POI location map, ECDF.
5. Residential noise analysis, only if the noise outputs of the simulation runs exist.

**Output**: `<base_dir>/output/<run>-output-berlinfiltered/<opportunity>/`, with maps in
`…/maps/<opportunity>/`.

**Used by the Rmd**: `citycenter/acc.csv`. Columns read there: `personId`, `income`,
`district`, `within`, `homeX`, `homeY`, `twalk_logSum`, `pt_logSum`, `car_logSum_base`,
`car_logSum_policy`, `mm_logSum_base`, `mm_logSum_policy`, `car_delta`, `mm_delta`.
The session objects (`mm_persons`, `df_acc`, `berlin_sf`, `ring_sf`,
`plot_person_delta_map`) are also what `utils/person_map_utils.R` works with.

## `combined_accessibility_analysis.Rmd`

**Settings**: `facs_dir` / `result_dir` (facility results), `activity_files` (MATSim
output_activities, for the duration weights), `citycenter_dir` (where `analysis.R` wrote
the city center results), and the inputs at the top of the `page-figure` chunk.

**Chunks**

| Chunk | What it does |
|---|---|
| `combined-setup`, `weights` | Paths; share of time Berlin residents spend at each activity type (`typical_duration_share`), renormalised over the 12 facility types. |
| `per-type-accessibility`, `combine` | Per-person log-sums for each facility type, then the duration-weighted sum over types (`Σ w · logSum`). Writes `acc_combined.csv`. |
| `summaries`, `box-plots`, `maps`, `ecdf` | Plots and tables for the combined accessibility alone. |
| `compare-setup` | Joins the combined facilities and the city center (`citycenter/acc.csv`); income deciles and the six income groups (0–10, 10–25, 25–50, 50–75, 75–90, 90–100 %). |
| `compare-*` | Side-by-side comparison figures (bar/box by income decile and LEZ, box plots, ECDF, maps). |
| `page-figure` | The one-page paper figure (panels 1–10) and `income_groups6.csv`. Run `compare-bar` first, it defines `bar_by_lez()`. |

**Output**: `<facs_dir>/output/combined-duration-weighted/`, comparison figures in
`compare-citycenter/`.
