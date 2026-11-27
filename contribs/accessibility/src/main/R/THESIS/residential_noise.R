read_daily_noise <- function(dir) {
  receivers <- read_delim(file.path(dir, "receiverPoints", "receiverPoints.csv"),
                          delim = ";", show_col_types = FALSE)
  stopifnot(!anyDuplicated(receivers$receiverPointId))
  energy_sum <- numeric(nrow(receivers))
  for (hour in 1:24) {
    path <- file.path(dir, "immissions", sprintf("immission_%d.0.csv", hour * 3600))
    hourly <- read_delim(path, delim = ";", show_col_types = FALSE, num_threads = 1)
    level <- hourly[[2]][match(receivers$receiverPointId, hourly[["Receiver Point Id"]])]
    if (anyDuplicated(hourly[["Receiver Point Id"]]) || any(!is.finite(level))) {
      stop("Incomplete or duplicate receiver levels in ", path)
    }
    # MATSim writes zero for an hour with no modeled road noise.
    energy_sum <- energy_sum + if_else(level == 0, 0, 10^(level / 10))
  }
  receivers %>%
    mutate(laeq = 10 * log10(na_if(energy_sum, 0) / 24))
}

read_noise_receivers <- function(noise_dirs) {
  noise_base <- read_daily_noise(noise_dirs[["base"]])
  noise_policy <- read_daily_noise(noise_dirs[["policy"]])
  noise_base %>%
    rename(noise_base_dba = laeq) %>%
    left_join(select(noise_policy, xCoord, yCoord, noise_policy_dba = laeq),
              by = c("xCoord", "yCoord"), relationship = "one-to-one") %>%
    st_as_sf(coords = c("xCoord", "yCoord"), crs = 25832, remove = FALSE)
}

write_residential_noise <- function(df_acc, noise_receivers, berlin_sf, ring_sf,
                                    output_dir, accessibility_label,
                                    accessibility_axis = "Multimodal accessibility change (utils, policy − base)") {
  noise_persons <- df_acc %>%
    select(personId, income, homeX, homeY, within, mm_delta)
  homes <- noise_persons %>%
    filter(is.finite(homeX), is.finite(homeY)) %>%
    st_as_sf(coords = c("homeX", "homeY"), crs = 25832)
  nearest <- st_nearest_feature(homes, noise_receivers)
  distance <- as.numeric(st_distance(homes, noise_receivers[nearest, ], by_element = TRUE))
  home_noise <- noise_receivers[nearest, ] %>%
    st_drop_geometry() %>%
    transmute(personId = homes$personId, receiverPointId, xCoord, yCoord,
              receiver_distance_m = distance, noise_base_dba, noise_policy_dba) %>%
    # Beyond the half-diagonal of a 250 m cell, the home is outside grid coverage.
    filter(receiver_distance_m <= 250 / sqrt(2) + 1e-6)

  noise_persons <- noise_persons %>%
    left_join(home_noise, by = "personId", relationship = "one-to-one") %>%
    mutate(noise_reduction_db = noise_base_dba - noise_policy_dba)
  write_csv(noise_persons, file.path(output_dir, "noise_by_person.csv"))

  noise_valid <- filter(noise_persons, is.finite(noise_reduction_db))
  message("Paired residential noise levels for ", nrow(noise_valid), " / ",
          nrow(noise_persons), " accessibility records.")

  if (nrow(noise_valid) > 0) {
    noise_label <- "Residential noise reduction (dB, base − policy)"
    noise_map <- noise_valid %>%
      distinct(xCoord, yCoord, noise_reduction_db) %>%
      st_as_sf(coords = c("xCoord", "yCoord"), crs = 25832)
    plot_noise_map <- ggplot() +
      geom_sf(data = berlin_sf, fill = "grey95", colour = "grey65", linewidth = 0.25) +
      geom_sf(data = noise_map, aes(colour = noise_reduction_db), shape = 15, size = 1.1) +
      geom_sf(data = ring_sf, fill = NA, colour = "grey30", linetype = "dashed", linewidth = 0.35) +
      scale_colour_gradient2(low = "#b2182b", mid = "grey80", high = "#2166ac",
                             name = "Noise reduction (dB)") +
      labs(title = "Road noise change at residential receiver points") +
      theme_void()
    ggsave(file.path(output_dir, "map_noise_reduction.png"), plot_noise_map,
           dpi = 300, width = 8, height = 6.5, bg = "white")

    plot_noise_income <- ggplot(filter(noise_valid, !is.na(income)),
                                aes(income, noise_reduction_db)) +
      geom_hline(yintercept = 0, linetype = "dashed", colour = "grey50") +
      geom_boxplot(outlier.alpha = 0.3) +
      stat_summary(fun = mean, geom = "point", shape = 23, fill = "white", size = 2.5) +
      labs(x = "Income group", y = noise_label)
    ggsave(file.path(output_dir, "boxplot_noise_by_income.png"), plot_noise_income,
           dpi = 300, width = 8, height = 5)
    ggsave(file.path(output_dir, "boxplot_noise_by_income_ring.png"),
           plot_noise_income + facet_grid(~within), dpi = 300, width = 10, height = 5)

    tradeoff <- filter(noise_valid, is.finite(mm_delta))
    plot_noise_accessibility <- ggplot(tradeoff, aes(mm_delta, noise_reduction_db)) +
      geom_bin_2d(bins = 65) +
      geom_hline(yintercept = 0, linetype = "dashed") +
      geom_vline(xintercept = 0, linetype = "dashed") +
      scale_fill_viridis_c(trans = "log10", name = "People per bin") +
      labs(x = accessibility_axis, y = noise_label,
           title = accessibility_label, subtitle = "Upper left shows quieter homes with lower accessibility") +
      theme_minimal()
    ggsave(file.path(output_dir, "noise_vs_accessibility.png"),
           plot_noise_accessibility + facet_grid(~within), dpi = 300, width = 10, height = 5)

    income_extremes <- tradeoff %>%
      mutate(
        income_band = case_when(
          income %in% c("500", "900") ~ "Very low income",
          income %in% c("4600", "5600") ~ "Very high income"
        ),
        income_band = factor(income_band, levels = c("Very low income", "Very high income")),
        within = factor(within, levels = c("Outside Ring", "Within Ring"))
      ) %>%
      filter(!is.na(income_band), !is.na(within))
    if (nrow(income_extremes) > 0) {
      plot_income_ring <- plot_noise_accessibility + facet_grid(income_band ~ within, drop = FALSE)
      plot_income_ring$data <- income_extremes
      ggsave(file.path(output_dir, "noise_vs_accessibility_income_ring.png"),
             plot_income_ring, dpi = 300, width = 10, height = 8, bg = "white")
    }
  }
}
