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

	private PtStatsCsv() {
	}

	public static List<Line<PtCustomerStats>> readCustomerStats(Path file, String delimiter) {
		return read(file, delimiter, PtCustomerStats.class);
	}

	public static List<Line<PtVehicleStats>> readVehicleStats(Path file, String delimiter) {
		return read(file, delimiter, PtVehicleStats.class);
	}

	/**
	 * Adds one row to each file. With {@code startNewFiles} (the first iteration of a run) the files are truncated and the
	 * header is written first, so that a restart does not append below the rows of an earlier run.
	 */
	public static void writeRows(String customerStatsFile, String vehicleStatsFile, String delimiter, @Nullable String runId, int iteration,
								 boolean startNewFiles, PtStatsSummaries.Rows rows) {
		write(customerStatsFile, delimiter, runId, iteration, startNewFiles, PtCustomerStats.class, rows.customerStats());
		write(vehicleStatsFile, delimiter, runId, iteration, startNewFiles, PtVehicleStats.class, rows.vehicleStats());
	}

	/** Fails if the header is not exactly the one this version writes. */
	private static <C extends Enum<C> & StatsColumn> List<Line<C>> read(Path file, String delimiter, Class<C> type) {
		List<CSVRecord> records;
		try (CSVParser parser = format(delimiter).parse(IOUtils.getBufferedReader(file.toString()))) {
			records = parser.getRecords();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		if (records.isEmpty()) {
			throw new IllegalStateException(file + " is empty; expected a header");
		}
		List<String> header = records.getFirst().toList();
		if (!header.equals(header(type))) {
			throw new IllegalStateException(file + ": unexpected header " + header + ", expected " + header(type));
		}
		C[] columns = type.getEnumConstants();
		List<Line<C>> result = new ArrayList<>();
		for (CSVRecord record : records.subList(1, records.size())) {
			if (record.size() != header.size()) {
				throw new IllegalStateException(file + ": row has " + record.size() + " cells, header " + header.size() + ": " + record.toList());
			}
			Map<C, Double> values = new EnumMap<>(type);
			for (int i = 0; i < columns.length; i++) {
				values.put(columns[i], Double.parseDouble(record.get(2 + i))); // after runId and iteration
			}
			result.add(new Line<>(record.get(0), Integer.parseInt(record.get(1)), StatsRow.of(type, values)));
		}
		return result;
	}

	private static <C extends Enum<C> & StatsColumn> void write(String file, String delimiter, @Nullable String runId, int iteration,
																  boolean startNewFile, Class<C> type, StatsRow<C> row) {
		try (CSVPrinter printer = new CSVPrinter(startNewFile ? IOUtils.getBufferedWriter(file) : IOUtils.getAppendingBufferedWriter(file),
			format(delimiter))) {
			if (startNewFile) {
				printer.printRecord(header(type));
			}
			printer.printRecord(values(runId, iteration, type, row));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** Quotes only cells that need it, such as a run id containing the delimiter; lines end in {@code \n}. */
	private static CSVFormat format(String delimiter) {
		return CSVFormat.DEFAULT.builder().setDelimiter(delimiter).setRecordSeparator('\n').get();
	}

	private static List<String> header(Class<? extends StatsColumn> type) {
		List<String> cells = new ArrayList<>(List.of(RUN_ID, ITERATION));
		for (StatsColumn column : type.getEnumConstants()) {
			cells.add(column.header());
		}
		return cells;
	}

	private static <C extends Enum<C> & StatsColumn> List<String> values(@Nullable String runId, int iteration, Class<C> type,
																		   StatsRow<C> row) {
		DecimalFormat format = new DecimalFormat();
		format.setDecimalFormatSymbols(new DecimalFormatSymbols(Locale.US));
		format.setMinimumIntegerDigits(1);
		format.setMaximumFractionDigits(2);
		format.setGroupingUsed(false);

		List<String> cells = new ArrayList<>(List.of(runId == null ? NO_RUN_ID : runId, Integer.toString(iteration)));
		for (C column : type.getEnumConstants()) {
			double value = row.get(column);
			// at most two decimals, as in DRT; NaN and infinities in Java notation so that they can be read back
			cells.add(Double.isFinite(value) ? format.format(value) : Double.toString(value));
		}
		return cells;
	}
}
