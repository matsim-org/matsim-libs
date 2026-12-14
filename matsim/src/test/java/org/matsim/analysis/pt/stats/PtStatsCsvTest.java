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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PtStatsCsvTest {

	private static final String DELIMITER = ";";

	@TempDir
	private Path dir;

	@Test
	void writeThenRead_returnsTheRowsWritten() {
		// at most two decimals and NaN survive the format exactly
		PtStatsSummaries.Rows iteration0 = rows(column -> column.ordinal() + 0.25);
		PtStatsSummaries.Rows iteration1 = rows(column -> column.ordinal() % 2 == 0 ? Double.NaN : -column.ordinal());

		PtStatsCsv.Writer writer = writer("run");
		writer.write(0, iteration0);
		writer.write(1, iteration1);

		assertThat(PtStatsCsv.readCustomerStats(customerFile(), DELIMITER)).containsExactly(
			new PtStatsCsv.Line<>("run", 0, iteration0.customerStats()),
			new PtStatsCsv.Line<>("run", 1, iteration1.customerStats()));
		assertThat(PtStatsCsv.readVehicleStats(vehicleFile(), DELIMITER)).containsExactly(
			new PtStatsCsv.Line<>("run", 0, iteration0.vehicleStats()),
			new PtStatsCsv.Line<>("run", 1, iteration1.vehicleStats()));
	}

	@Test
	void noRunId_isWrittenAsNa() {
		PtStatsSummaries.Rows rows = rows(column -> 1);
		writer(null).write(0, rows);

		assertThat(PtStatsCsv.readCustomerStats(customerFile(), DELIMITER))
			.containsExactly(new PtStatsCsv.Line<>(PtStatsCsv.NO_RUN_ID, 0, rows.customerStats()));
	}

	@Test
	void restartedRun_replacesTheRowsOfTheEarlierRun() {
		PtStatsSummaries.Rows oldRun = rows(column -> 1);
		PtStatsSummaries.Rows newRun = rows(column -> 2);
		PtStatsCsv.Writer earlierRun = writer("old");
		earlierRun.write(0, oldRun);
		earlierRun.write(1, oldRun);

		writer("new").write(0, newRun);

		assertThat(PtStatsCsv.readCustomerStats(customerFile(), DELIMITER))
			.containsExactly(new PtStatsCsv.Line<>("new", 0, newRun.customerStats()));
		assertThat(PtStatsCsv.readVehicleStats(vehicleFile(), DELIMITER))
			.containsExactly(new PtStatsCsv.Line<>("new", 0, newRun.vehicleStats()));
	}

	@Test
	void write_roundsToTwoDecimals() {
		writer(null).write(0, rows(column -> 1.23456));

		assertThat(PtStatsCsv.readCustomerStats(customerFile(), DELIMITER).getFirst().stats().get(PtCustomerStats.WAIT_AVERAGE))
			.isEqualTo(1.23);
	}

	@Test
	void write_writesUnquotedDelimitedLines() throws IOException {
		writer("run").write(0, rows(column -> 1.5));

		String header = Arrays.stream(PtCustomerStats.values()).map(PtCustomerStats::header).collect(Collectors.joining(DELIMITER));
		String values = Arrays.stream(PtCustomerStats.values()).map(column -> "1.5").collect(Collectors.joining(DELIMITER));
		assertThat(Files.readString(customerFile())).isEqualTo("runId;iteration;" + header + "\nrun;0;" + values + "\n");
	}

	@Test
	void runIdWithTheDelimiter_isReadBack() {
		PtStatsSummaries.Rows rows = rows(column -> 1);
		writer("a;b").write(0, rows);

		assertThat(PtStatsCsv.readCustomerStats(customerFile(), DELIMITER))
			.containsExactly(new PtStatsCsv.Line<>("a;b", 0, rows.customerStats()));
	}

	@Test
	void read_failsOnAnotherHeader() throws IOException {
		Files.writeString(customerFile(), "runId;iteration;rides\nNA;0;1\n");

		assertThatThrownBy(() -> PtStatsCsv.readCustomerStats(customerFile(), DELIMITER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unexpected header");
	}

	/** A customer and a vehicle row whose every column has {@code value}. */
	private static PtStatsSummaries.Rows rows(ToDoubleFunction<Enum<?>> value) {
		return new PtStatsSummaries.Rows(row(PtCustomerStats.class, value), row(PtVehicleStats.class, value));
	}

	private static <C extends Enum<C> & StatsColumn> StatsRow<C> row(Class<C> type, ToDoubleFunction<Enum<?>> value) {
		Map<C, Double> values = new EnumMap<>(type);
		for (C column : type.getEnumConstants()) {
			values.put(column, value.applyAsDouble(column));
		}
		return StatsRow.of(type, values);
	}

	private PtStatsCsv.Writer writer(String runId) {
		return new PtStatsCsv.Writer(customerFile().toString(), vehicleFile().toString(), DELIMITER, runId);
	}

	private Path customerFile() {
		return dir.resolve(PtStatsCsv.CUSTOMER_STATS_FILE);
	}

	private Path vehicleFile() {
		return dir.resolve(PtStatsCsv.VEHICLE_STATS_FILE);
	}
}
