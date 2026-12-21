package org.matsim.contrib.drt.optimizer.constraints;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.matsim.core.config.ReflectiveConfigGroup;

/**
 * Chooses the optimization constraints set of a request by where it starts or ends. If this parameter set is present
 * in {@link DrtOptimizationConstraintsParams}, the {@link SpatialConstraintSetChooser} is bound automatically.
 *
 * @author nkuehnel / MOIA
 */
public final class SpatialConstraintSetChooserParams extends ReflectiveConfigGroup {

	public static final String SET_NAME = "spatialConstraintSetChooser";

	public enum TripEnd {ORIGIN, DESTINATION, BOTH}

	@Parameter
	@Comment("GIS file (shp or gpkg) with polygons. Each polygon names the constraints set that applies inside it."
			+ " Geometries are reprojected to the global coordinate system if the file declares a different one."
			+ " Requests outside all polygons get the default constraints set.")
	@NotBlank
	private String zonesFile;

	@Parameter
	@Comment("Attribute of the polygons that holds the constraintSetName of the constraints set to use."
			+ " Shapefiles cut attribute names to 10 characters.")
	@NotBlank
	private String constraintSetAttribute = "constraint";

	@Parameter
	@Comment("Which end of the trip decides: ORIGIN (access stop), DESTINATION (egress stop) or BOTH. With BOTH, and"
			+ " wherever polygons overlap, the constraints set listed first in the config wins.")
	@NotNull
	private TripEnd tripEnd = TripEnd.ORIGIN;

	public SpatialConstraintSetChooserParams() {
		super(SET_NAME);
	}

	public String getZonesFile() {
		return zonesFile;
	}

	public void setZonesFile(String zonesFile) {
		this.zonesFile = zonesFile;
	}

	public String getConstraintSetAttribute() {
		return constraintSetAttribute;
	}

	public void setConstraintSetAttribute(String constraintSetAttribute) {
		this.constraintSetAttribute = constraintSetAttribute;
	}

	public TripEnd getTripEnd() {
		return tripEnd;
	}

	public void setTripEnd(TripEnd tripEnd) {
		this.tripEnd = tripEnd;
	}
}
