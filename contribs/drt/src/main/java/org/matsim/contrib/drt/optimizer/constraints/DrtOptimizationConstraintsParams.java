package org.matsim.contrib.drt.optimizer.constraints;

import com.google.common.base.Verify;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ReflectiveConfigGroup;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsSet.DEFAULT_PARAMS_NAME;

/**
 * @author nkuehnel / MOIA
 */
public class DrtOptimizationConstraintsParams extends ReflectiveConfigGroup {

	public static final String SET_NAME = "drtOptimizationConstraints";

    private final Supplier<DrtOptimizationConstraintsSet> optimizationConstraintsSetSupplier;

    private DrtOptimizationConstraintsSetImpl defaultConstraintSet;

    private SpatialConstraintSetChooserParams spatialConstraintSetChooserParams;

    public DrtOptimizationConstraintsParams() {
        this(DrtOptimizationConstraintsSetImpl::new);
    }

    public DrtOptimizationConstraintsParams(Supplier<DrtOptimizationConstraintsSet> supplier) {
        super(SET_NAME);
        this.optimizationConstraintsSetSupplier = supplier;
    }

    @Override
    protected void checkConsistency(Config config) {
        super.checkConsistency(config);
        List<DrtOptimizationConstraintsSet> drtOptimizationConstraintsSets = getDrtOptimizationConstraintsSets();

        Verify.verify(!drtOptimizationConstraintsSets.isEmpty(),
                "At least one DrtOptimizationConstraintsParams is required.");
        Verify.verify(drtOptimizationConstraintsSets.stream()
                        .map(DrtOptimizationConstraintsSet::getConstraintSetName)
                        .distinct()
                        .count() == drtOptimizationConstraintsSets.size(),
                "Cannot have DrtOptimizationConstraintsParams with identical names.");
    }

    public List<DrtOptimizationConstraintsSet> getDrtOptimizationConstraintsSets() {
        return  getParameterSets(DrtOptimizationConstraintsSet.SET_NAME).stream()
                .filter(DrtOptimizationConstraintsSet.class::isInstance)
                .map(DrtOptimizationConstraintsSet.class::cast)
                .toList();
    }

    public DrtOptimizationConstraintsSetImpl addOrGetDefaultDrtOptimizationConstraintsSet() {
        if (defaultConstraintSet == null) {
            addParameterSet( new DrtOptimizationConstraintsSetImpl());
        }
        return defaultConstraintSet;
    }

    @Override
    public ConfigGroup createParameterSet(final String type) {
        switch ( type ) {
            case DrtOptimizationConstraintsSet.SET_NAME:
                return optimizationConstraintsSetSupplier.get();
            case SpatialConstraintSetChooserParams.SET_NAME:
                return new SpatialConstraintSetChooserParams();
            default:
                throw new IllegalArgumentException( "unknown set type "+type );
        }
    }

    /**
     * @return the parameters of the spatial constraints set choice, if the constraints set is chosen by location
     */
    public Optional<SpatialConstraintSetChooserParams> getSpatialConstraintSetChooserParams() {
        return Optional.ofNullable(spatialConstraintSetChooserParams);
    }

    public void addParameterSet(final ConfigGroup set) {
        if (set instanceof SpatialConstraintSetChooserParams spatialParams) {
            Verify.verify(spatialConstraintSetChooserParams == null,
                    "Cannot have more than one %s parameter set.", SpatialConstraintSetChooserParams.SET_NAME);
            spatialConstraintSetChooserParams = spatialParams;
        }
        if(set instanceof DrtOptimizationConstraintsSetImpl defaultSetImpl) {
            if(DEFAULT_PARAMS_NAME.equals(defaultSetImpl.getConstraintSetName())) {
                if(defaultConstraintSet == null) {
                    defaultConstraintSet = defaultSetImpl;
                } else {
                    throw new IllegalArgumentException("Cannot have two optimization constraints sets with set name 'default'.");
                }
            }
        }
        super.addParameterSet(set);
    }

    @Override
    public boolean removeParameterSet(final ConfigGroup set) {
        boolean removed = super.removeParameterSet(set);
        if (removed && set == spatialConstraintSetChooserParams) {
            spatialConstraintSetChooserParams = null;
        }
        return removed;
    }


        /**
         * for backwards compatibility with old drt config groups
         */
    public void handleAddUnknownParam(final String paramName, final String value) {
        switch (paramName) {
            case "maxWaitTime":
            case "maxTravelTimeAlpha":
            case "maxTravelTimeBeta":
            case "maxAbsoluteDetour":
            case "maxDetourAlpha":
            case "maxDetourBeta":
            case "maxAllowedPickupDelay":
            case "rejectRequestIfMaxWaitOrTravelTimeViolated":
            case "maxWalkDistance":
                addOrGetDefaultDrtOptimizationConstraintsSet().addParam(paramName, value);
                break;
            default:
                super.handleAddUnknownParam(paramName, value);
        }
    }
}