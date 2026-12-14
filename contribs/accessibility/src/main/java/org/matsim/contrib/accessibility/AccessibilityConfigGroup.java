/* *********************************************************************** *
 * project: org.matsim.*                                                   *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2012 by the members listed in the COPYING,        *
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

package org.matsim.contrib.accessibility;

import java.util.*;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.core.config.ReflectiveConfigGroup;
import org.matsim.core.utils.collections.CollectionUtils;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;

import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;

/**
 * @author thomas, nagel, dziemke
 */
public final class AccessibilityConfigGroup extends ReflectiveConfigGroup{
	// yyyy todo: change in similar way as with other modes ("_mode")

	private static final String COMPUTING_MODES = "computingModes";
	private static final String USING_CUSTOM_BOUNDING_BOX = "usingCustomBoundingBox";
	private static final String BOUNDING_BOX_TOP = "boundingBoxTop";
	private static final String BOUNDING_BOX_BOTTOM = "boundingBoxBottom";
	private static final String BOUNDING_BOX_LEFT = "boundingBoxLeft";
	private static final String BOUNDING_BOX_RIGHT = "boundingBoxRight";

	@SuppressWarnings("unused")
	private static final Logger LOG = LogManager.getLogger(AccessibilityConfigGroup.class);

	public static final String GROUP_NAME = "accessibility";

	private static final String ACCESSIBILITY_MEASURE_TYPE = "accessibilityMeasureType";
	private static final String PERSON_BASED = "personBased";

	public enum AccessibilityMeasureType{logSum, rawSum, gravity}
	private AccessibilityMeasureType accessibilityMeasureType = AccessibilityMeasureType.logSum;

	private static final String USE_OPPORTUNITY_WEIGHTS = "useOpportunityWeights";
	private boolean useOpportunityWeights = false;
	private static final String WEIGHT_EXPONENT = "weightExponent";
	private Double weightExponent = 1.;

	private static final String USE_PARALLELIZATION = "useParallelization";
	private boolean useParallelization = true;
	private static final String WRITE_DRT_STOP_PAIRS = "writeDrtStopPairs";
	private boolean writeDrtStopPairs = false;
	private static final String INCLUDE_DAILY_MONETARY_CONSTANT = "includeDailyMonetaryConstant";
	private boolean includeDailyMonetaryConstant = false;

//	private static final String ACCESSIBILITY_DESTINATION_SAMPLING_RATE = "accessibilityDestinationSamplingRate";
//	private Double accessibilityDestinationSamplingRate;

	private static final String MEASURE_POINT_GEOMETRY_PROVISION = "measurePointGeometryProvision";
	public enum MeasurePointGeometryProvision{autoCreate, fromShapeFile}
	private MeasurePointGeometryProvision measurePointGeometryProvision = MeasurePointGeometryProvision.autoCreate;

	private double boundingBoxTop;
	private double boundingBoxLeft;
    private double boundingBoxRight;
    private double boundingBoxBottom;

	private boolean personBased = false;

	/**
	 * @return whether results are reported per person (one row per person and time of day, keyed by person id) instead of per
	 * measure point. Requires {@link AreaOfAccesssibilityComputation#fromPopulation}.
	 */
	@StringGetter(PERSON_BASED)
	public boolean isPersonBased(){
		return this.personBased;
	}

	/**
	 * @param personBased if true, results are reported per person (to {@link PersonDataExchangeInterface} listeners and as one
	 * CSV row per person and time of day) instead of per measure point. Requires {@link AreaOfAccesssibilityComputation#fromPopulation}.
	 */
	@StringSetter(PERSON_BASED)
	public void setPersonBased(boolean personBased){
		this.personBased = personBased;
	}

	private Integer tileSize_m;
	private String shapeFileCellBasedAccessibility;

	private static final String AREA_OF_ACC_COMP = "areaOfAccessibilityComputation";
	public enum AreaOfAccesssibilityComputation{fromNetwork, fromBoundingBox, fromBoundingBoxHexagons, fromShapeFile, fromFacilitiesFile, fromFacilitiesObject,
		/**
		 * One measure point per person, at the coordinate given by the numeric person attributes {@code home_x} and {@code home_y}.
		 * Persons without these attributes are skipped. Geoserver and QGis output and additional facility data are not supported.
		 */
		fromPopulation}
	private AreaOfAccesssibilityComputation areaOfAccessibilityComputation = AreaOfAccesssibilityComputation.fromNetwork;
	private Set<Modes4Accessibility> isComputingMode = EnumSet.noneOf(Modes4Accessibility.class);

	private String outputCrs = null;
	private static final String OUTPUT_CRS="outputCRS";

	@StringSetter(COMPUTING_MODES)
	private void setComputingModes(String value) {
		isComputingMode = Arrays.stream(value.split(",")).map(String::trim).map(Modes4Accessibility::valueOf).collect(Collectors.toSet());
	}
	@StringGetter(COMPUTING_MODES)
	private String getComputingModesAsString() {

		return CollectionUtils.setToString(isComputingMode.stream().map(Enum::toString).collect(Collectors.toSet()));
	}

	@StringGetter(OUTPUT_CRS)
	public String getOutputCrs() {
		return this.outputCrs;
	}
	@StringSetter(OUTPUT_CRS)
	public void setOutputCrs(String outputCrs) {
		this.outputCrs = outputCrs;
	}

	private String measuringPointsFile;
	private static final String MEASURING_POINTS_FILE="measuringPointsFile";

	@StringGetter(MEASURING_POINTS_FILE)
	public String getMeasuringPointsFile(){
		return this.measuringPointsFile;
	}

	@StringSetter(MEASURING_POINTS_FILE)
	public void setMeasuringPointsFile(String measuringPointsFile){
		this.measuringPointsFile = measuringPointsFile;
	}

	// Optional; only used if measuring points are set directly
	private ActivityFacilities measuringPointsFacilities;
	private Map<Id<ActivityFacility>, Geometry> measurePointGeometryMap;

	public static final String TIME_OF_DAY = "timeOfDay";
	private List<Double> timeOfDay = List.of(8.*3600);

	public AccessibilityConfigGroup() {
		super(GROUP_NAME);
		isComputingMode.add(Modes4Accessibility.freespeed);
	}

	@Override
	public Map<String,String> getComments() {
		Map<String,String> map = new TreeMap<>() ;

		map.put(TIME_OF_DAY, "time of day at which trips for accessibility computations are assumed to start");

//		map.put(ACCESSIBILITY_DESTINATION_SAMPLING_RATE, "if only a sample of destinations should be used " +
//				"(reduces accuracy -- not recommended except when necessary for computational speed reasons)");

		map.put(ACCESSIBILITY_MEASURE_TYPE, "defines type of measure for accessibility computation.");

		map.put(USING_CUSTOM_BOUNDING_BOX, "true if custom bounding box should be used for accessibility computation (otherwise e.g. extent of network will be used)");
		map.put(BOUNDING_BOX_BOTTOM,"custom bounding box parameters for accessibility computation (if enabled)");

		StringBuilder stb = new StringBuilder() ;
		for (AreaOfAccesssibilityComputation val : AreaOfAccesssibilityComputation.values()) {
			stb.append(val.toString() ) ;
			stb.append( " " ) ;
		}
		map.put(AREA_OF_ACC_COMP, "method to determine the area for which the accessibility will be computed; possible values: " + stb
				+ "; fromPopulation uses one measure point per person at the numeric person attributes home_x/home_y (persons without them are skipped) "
				+ "and does not support Geoserver/QGis output or additional facility data");

		map.put(PERSON_BASED, "if true, accessibilities are reported per person (CSV rows keyed by person id instead of measure point id and coordinates). "
				+ "Requires " + AREA_OF_ACC_COMP + "=" + AreaOfAccesssibilityComputation.fromPopulation + ". "
				+ "Utilities are then computed with each person's scoring parameters (ScoringParametersForPerson), e.g. an income-dependent "
				+ "marginal utility of money.");

		map.put(INCLUDE_DAILY_MONETARY_CONSTANT, "if true, the mode's dailyMonetaryConstant (scoring modeParams), weighted by the "
				+ "(person's) marginal utility of money, is added to the utility of every trip to an opportunity. Default: false");

		map.put(MEASURING_POINTS_FILE, "if the accibility is computed using the `fromFile` option, " +
				"the this must be the file containing the measuring points' coordinates. ");
		return map ;
	}

	public AccessibilityConfigGroup setComputingAccessibilityForMode( Modes4Accessibility mode, boolean val ) {
		if (val) {
			this.isComputingMode.add(mode);
		} else {
			this.isComputingMode.remove(mode);
		}
		return this;
	}

	public Set<Modes4Accessibility> getIsComputingMode() {
		return isComputingMode;
	}
	public Set<String> getModes() {
		Set<String> result = new HashSet<>() ;
		for( Modes4Accessibility modes4Accessibility : isComputingMode ){
			result.add(  modes4Accessibility.name() ) ;
		}
		return result ;
	}


	// NOTE: It seems ok to have the string constants immediately here since having them separately really does not help
	// keeping the code compact

	@StringGetter("tileSize_m")
    public Integer getTileSize() {
		return this.tileSize_m;
    }

	/**
	 * Set the size of the tiles (in meters if a metric CRS is used).
	 * If a square grid is created, this value will be used as the side length of each square.
	 * If a hexagon pattern is created, this value will be used as the maximum diameter of every hexagon.
	 */
	@StringSetter("tileSize_m")
    public void setTileSize_m(int value) {
		if (value <= 0) {
			throw new IllegalArgumentException("Tile size must be greater than zero.");
		}
		if (value < 100) {
			LOG.warn("Tile size = " + value + ". This is a comparatively small value, which may lead to computational problems.");
		}
		this.tileSize_m = value;
    }

	@StringGetter("extentOfAccessibilityComputationShapeFile")
    public String getShapeFileCellBasedAccessibility() {
        return this.shapeFileCellBasedAccessibility;
    }
	@StringSetter("extentOfAccessibilityComputationShapeFile")
    public void setShapeFileCellBasedAccessibility(String value) {
        this.shapeFileCellBasedAccessibility = value;
    }

	// unused but needed for reading and writing config file
	@StringSetter(TIME_OF_DAY)
	private void setTimeOfDayAsString(String value) {
		this.timeOfDay = Arrays.stream(value.split(",")).map(String::trim).map(Double::valueOf).collect(Collectors.toList());
	}
	// unused but needed for reading and writing config file
	@StringGetter(TIME_OF_DAY)
	private String getTimeOfDayAsString() {
		return CollectionUtils.setToString(timeOfDay.stream().map(Object::toString).collect(Collectors.toSet()));
	}


	public List<Double> getTimeOfDay() {
		return this.timeOfDay ;
	}

	public AccessibilityConfigGroup setTimeOfDay(Double timeOfDay) {
		this.timeOfDay = List.of(timeOfDay);
		return this;
	}

	public AccessibilityConfigGroup setTimeOfDay(List<Double> timeOfDay) {
		this.timeOfDay = timeOfDay;
		return this;
	}


    @StringGetter(MEASURE_POINT_GEOMETRY_PROVISION)
    public MeasurePointGeometryProvision getMeasurePointGeometryProvision() {
        return this.measurePointGeometryProvision;
    }
    @StringSetter(MEASURE_POINT_GEOMETRY_PROVISION)
    public AccessibilityConfigGroup setMeasurePointGeometryProvision(MeasurePointGeometryProvision measurePointGeometryProvision) {
        this.measurePointGeometryProvision = measurePointGeometryProvision;
	    return this;
    }
    @StringGetter(ACCESSIBILITY_MEASURE_TYPE)
    public AccessibilityMeasureType getAccessibilityMeasureType() {
        return this.accessibilityMeasureType;
    }
    @StringSetter(ACCESSIBILITY_MEASURE_TYPE)
    public AccessibilityConfigGroup setAccessibilityMeasureType(AccessibilityMeasureType accessibilityMeasureType) {
        this.accessibilityMeasureType = accessibilityMeasureType;
	    return this;
    }

	// yyyy change the following Boolean to an enum
    @StringGetter(USE_OPPORTUNITY_WEIGHTS)
    public boolean isUseOpportunityWeights() {
    	return useOpportunityWeights;
    }
    @StringSetter(USE_OPPORTUNITY_WEIGHTS)
    public AccessibilityConfigGroup setUseOpportunityWeights(Boolean useOpportunityWeights) {
    	this.useOpportunityWeights = useOpportunityWeights;
	    return this;
    }

	// yyyy change the following Boolean to an enum
	@StringGetter(USE_PARALLELIZATION)
	public boolean isUseParallelization() {
		return useParallelization;
	}
	@StringSetter(USE_PARALLELIZATION)
	public AccessibilityConfigGroup setUseParallelization(Boolean useParallelization) {
		this.useParallelization = useParallelization;
		return this;
	}

	@StringGetter(WRITE_DRT_STOP_PAIRS)
	public boolean isWriteDrtStopPairs() {
		return writeDrtStopPairs;
	}

	/** Export queried stop/link pairs; door-to-door services leave stop-ID columns empty. */
	@StringSetter(WRITE_DRT_STOP_PAIRS)
	public AccessibilityConfigGroup setWriteDrtStopPairs(boolean writeDrtStopPairs) {
		this.writeDrtStopPairs = writeDrtStopPairs;
		return this;
	}

	@StringGetter(INCLUDE_DAILY_MONETARY_CONSTANT)
	public boolean isIncludeDailyMonetaryConstant() {
		return includeDailyMonetaryConstant;
	}

	/**
	 * @param includeDailyMonetaryConstant if true, the mode's daily monetary constant, weighted by the (person's) marginal utility of
	 * money, is added to the utility of every trip. The constant is a per-day cost, so this treats each trip as the only trip of the day.
	 */
	@StringSetter(INCLUDE_DAILY_MONETARY_CONSTANT)
	public AccessibilityConfigGroup setIncludeDailyMonetaryConstant(boolean includeDailyMonetaryConstant) {
		this.includeDailyMonetaryConstant = includeDailyMonetaryConstant;
		return this;
	}
    @StringGetter(WEIGHT_EXPONENT)
    public double getWeightExponent() {
    	return weightExponent;
    }
    @StringSetter(WEIGHT_EXPONENT)
    public AccessibilityConfigGroup setWeightExponent(double weightExponent) {
    	this.weightExponent = weightExponent;
	    return this;
    }
    @StringGetter(BOUNDING_BOX_TOP)
    public double getBoundingBoxTop() {
        return this.boundingBoxTop;
    }
    @StringSetter(BOUNDING_BOX_TOP)
    public AccessibilityConfigGroup setBoundingBoxTop(double value) {
        this.boundingBoxTop = value;
	    return this;
    }
    @StringGetter(BOUNDING_BOX_LEFT)
    public double getBoundingBoxLeft() {
        return this.boundingBoxLeft;
    }
    @StringSetter(BOUNDING_BOX_LEFT)
    public AccessibilityConfigGroup setBoundingBoxLeft(double value) {
        this.boundingBoxLeft = value;
	    return this;
    }
    @StringGetter(BOUNDING_BOX_RIGHT)
    public double getBoundingBoxRight() {
        return this.boundingBoxRight;
    }
    @StringSetter(BOUNDING_BOX_RIGHT)
    public AccessibilityConfigGroup setBoundingBoxRight(double value) {
        this.boundingBoxRight = value;
	    return this;
    }
    @StringGetter(BOUNDING_BOX_BOTTOM)
    public double getBoundingBoxBottom() {
        return this.boundingBoxBottom;
    }
    @StringSetter(BOUNDING_BOX_BOTTOM)
    public AccessibilityConfigGroup setBoundingBoxBottom(double value) {
        this.boundingBoxBottom = value;
	    return this;
    }

    /**
	 * helper method to set bounding box in code
	 */
    public AccessibilityConfigGroup setEnvelope( Envelope envelope ) {
	    this.boundingBoxBottom = envelope.getMinY() ;
	    this.boundingBoxLeft = envelope.getMinX() ;
	    this.boundingBoxRight = envelope.getMaxX() ;
	    this.boundingBoxTop = envelope.getMaxY() ;
	    return this;
    }

    @StringGetter(AREA_OF_ACC_COMP)
	public AreaOfAccesssibilityComputation getAreaOfAccessibilityComputation() {
		return areaOfAccessibilityComputation;
	}

    @StringSetter(AREA_OF_ACC_COMP)
	public AccessibilityConfigGroup setAreaOfAccessibilityComputation(AreaOfAccesssibilityComputation areaOfAccessibilityComputation) {
	    this.areaOfAccessibilityComputation = areaOfAccessibilityComputation ;
	    return this;
	}

    /**
	 * helper method to set measuring points in code
	 */
    public void setMeasuringPointsFacilities(ActivityFacilities measuringPointsFacilities) {
		this.measuringPointsFacilities = measuringPointsFacilities;
    }

    public ActivityFacilities getMeasuringPointsFacilities(){
		return this.measuringPointsFacilities;
	}

    public void setMeasurePointGeometryMap(Map<Id<ActivityFacility>, Geometry> measurePointGeometryMap) {
    	if (measuringPointsFacilities.getFacilities() == null) {
    		throw new RuntimeException("Setting geometries of measure points does not make sense if measure points are not yet set!");
    	}
		this.measurePointGeometryMap = measurePointGeometryMap;
    }

    public Map<Id<ActivityFacility>, Geometry> getMeasurePointGeometryMap(){
		return this.measurePointGeometryMap;
	}
}
