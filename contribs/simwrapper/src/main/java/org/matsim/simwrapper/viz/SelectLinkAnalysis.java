package org.matsim.simwrapper.viz;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.HashMap;
import java.util.Map;

/**
 * Provide map based plots.
 */
public final class SelectLinkAnalysis extends VizMap<SelectLinkAnalysis> {

	private final Map<String, String> datasets = new HashMap<>();
	public double[] center;
	public Double zoom;

	/**
	 * Set to true for this map to have independent center/zoom/motion
	 */
	public Boolean mapIsIndependent;

	public Display display = new Display();

	public SelectLinkAnalysis() {
		super("selectlink");
	}

	// customize type of map
	public SelectLinkAnalysis(String name) {
		super(name);
	}

	// this sets nothing
	public String setNetwork(String file) {
		return file;
	}

	/**
	 * Add named dataset to the map. This name can be referenced in the display section.
	 */
	public SelectLinkAnalysis addDataset(String name, String file) {
		datasets.put(name, file);
		return this;
	}

	/**
	 * Display section for various attributes.
	 */
	public static final class Display {

		public DisplaySettings lineWidth = new DisplaySettings();

		public DisplaySettings lineColor = new DisplaySettings();

		public DisplaySettings fill = new DisplaySettings();

		public DisplaySettings fillHeight = new DisplaySettings();

		public DisplaySettings radius = new DisplaySettings();

	}


	/**
	 * Generalized display settings.
	 */
	public static final class DisplaySettings {

		@JsonProperty(required = true)
		public String dataset;

		@JsonProperty(required = true)
		public String columnName;

		@JsonProperty(required = true)
		public String normalize;

		@JsonProperty(required = true)
		public String join;

		public Double scaleFactor;
		@JsonProperty()
		public String[] fixedColors;

		private Map<String, Object> colorRamp;

		/**
		 * Set the color ramp name.
		 */
		public DisplaySettings setColorRamp(String ramp) {
			colorRamp = Map.of("ramp", ramp);
			return this;
		}

		/**
		 * Sets the full color ramps settings.
		 */
		public DisplaySettings setColorRamp(String ramp, int steps, boolean reverse, String breakpoints) {
			colorRamp = Map.of("ramp", ramp, "reverse", reverse, "steps", steps, "breakpoints", breakpoints);
			return this;
		}

		public DisplaySettings setColorRamp(String ramp, int steps, boolean reverse) {
			colorRamp = Map.of("ramp", ramp, "reverse", reverse, "steps", steps);
			return this;
		}
		public DisplaySettings setColorRamp(int steps, String breakpoints) {
			colorRamp = Map.of("steps", steps, "breakpoints", breakpoints);
			return this;
		}
	}
}
