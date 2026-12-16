package org.matsim.contrib.ev.strategic.chargerwaitingtime;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.core.utils.io.IOUtils;

import com.google.common.base.Preconditions;

public final class ChargerEstimationContainer {
	public record Item(double waitTime, double failureProbability) {
		public Item {
			Preconditions.checkArgument(Double.isFinite(waitTime));
			Preconditions.checkArgument(waitTime >= 0.0);
			Preconditions.checkArgument(Double.isFinite(failureProbability));
			Preconditions.checkArgument(failureProbability >= 0.0);
			Preconditions.checkArgument(failureProbability <= 1.0);
		}
	}

	static final Item ZERO = new Item(0.0, 0.0);
	private final ChargerEstimationBinning binning;

	private final Map<Id<Charger>, List<Item>> data;

	public ChargerEstimationContainer(ChargerEstimationBinning settings, Map<Id<Charger>, List<Item>> data) {
		this.binning = settings;
		this.data = data;

		for (var row : data.entrySet()) {
			Preconditions.checkArgument(row.getValue().size() == settings.bins);
		}
	}

	public ChargerEstimationContainer(ChargerEstimationBinning settings) {
		this(settings, new HashMap<>());
	}

	public Item getByTime(Id<Charger> chargerId, double time) {
		return getByIndex(chargerId, binning.bin(time));
	}

	public Item getByIndex(Id<Charger> chargerId, int bin) {
		List<Item> items = data.get(chargerId);
		return items == null ? ZERO : items.get(bin);
	}

	public Set<Id<Charger>> getObservedIds() {
		return data.keySet();
	}

	public void write(URL outputUrl, String delimiter) throws IOException {
		BufferedWriter writer = IOUtils.getBufferedWriter(outputUrl);

		writer.write(String.join(delimiter, "chargerId", "binIndex", "waitTime", "failureProbability") + "\n");

		for (var entry : data.entrySet()) {
			Id<Charger> chargerId = entry.getKey();
			List<Item> items = entry.getValue();

			for (int k = 0; k < binning.bins; k++) {
				Item item = items.get(k);

				writer.write(String.join(delimiter, chargerId.toString(), String.valueOf(k),
						String.valueOf(item.waitTime()), String.valueOf(item.failureProbability())) + "\n");
			}
		}

		writer.close();
	}

	public void read(URL inputUrl, String delimiter) throws IOException {
		BufferedReader reader = IOUtils.getBufferedReader(inputUrl);

		String line = null;
		List<String> header = null;

		data.clear();

		while ((line = reader.readLine()) != null) {
			List<String> row = List.of(line.split(Pattern.quote(delimiter)));

			if (header == null) {
				header = row;
			} else {
				Id<Charger> chargerId = Id.create(row.get(header.indexOf("chargerId")), Charger.class);
				int binIndex = Integer.parseInt(row.get(header.indexOf("binIndex")));
				double waitTime = Double.parseDouble(row.get(header.indexOf("waitTime")));
				double failureProbability = Double.parseDouble(row.get(header.indexOf("failureProbability")));

				List<Item> items = data.computeIfAbsent(chargerId,
						id -> new ArrayList<>(Collections.nCopies(binning.bins, null)));
				items.set(binIndex, new Item(waitTime, failureProbability));
			}
		}

		// fill up empty observations
		for (var entry : data.entrySet()) {
			List<Item> items = entry.getValue();

			for (int k = 0; k < items.size(); k++) {
				if (items.get(k) == null) {
					items.set(k, ZERO);
				}
			}
		}

		reader.close();
	}
}
