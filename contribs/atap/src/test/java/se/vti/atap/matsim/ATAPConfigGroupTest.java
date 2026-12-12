package se.vti.atap.matsim;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import se.vti.atap.matsim.ATAPConfigGroup.DistanceTransformation;

class ATAPConfigGroupTest {

	@Test
	void replanningRateFollowsPowerLawInIteration() {
		final ATAPConfigGroup config = new ATAPConfigGroup();
		config.setInitialStepSizeFactor(2.0);
		config.setReplanningRateIterationExponent(-0.5);
		final var rate = config.newIterationToTargetReplanningRate();
		assertEquals(2.0, rate.apply(0), 1e-12);
		assertEquals(1.0, rate.apply(3), 1e-12); // 2 * 4^-0.5
		assertEquals(0.2, rate.apply(99), 1e-12); // 2 * 100^-0.5
	}

	@Test
	void defaultDistanceTransformationIsLinearPlusQuadratic() {
		final DistanceTransformation t = new ATAPConfigGroup().newDistanceTransformation();
		assertEquals(0.0, t.transform(0.0, 10.0), 0.0);
		assertEquals(3.0 + 9.0, t.transform(3.0, 10.0), 1e-12);
	}

	@Test
	void distanceTransformationCombinesSelectedTerms() {
		final ATAPConfigGroup config = new ATAPConfigGroup();
		config.setUseLinearDistance(false);
		config.setUseQuadraticDistance(false);
		config.setUseExponentialDistance(true);
		config.setUseLogarithmicDistance(true);
		final DistanceTransformation t = config.newDistanceTransformation();
		assertEquals((Math.exp(2.0) - 1.0) + Math.log(3.0), t.transform(2.0, 10.0), 1e-12);
	}

	@Test
	void normalizationDividesByMaximumDistanceBeforeTransforming() {
		final ATAPConfigGroup config = new ATAPConfigGroup();
		config.setNormalizeDistance(true);
		final DistanceTransformation t = config.newDistanceTransformation();
		assertEquals(0.5 + 0.25, t.transform(5.0, 10.0), 1e-12);
	}

	@Test
	void strategySetsRoundTripThroughStringRepresentation() {
		final ATAPConfigGroup config = new ATAPConfigGroup();
		config.setCheapStrategies(" A , B ");
		assertEquals("A,B", config.getCheapStrategies());
		config.setExpensiveStrategies("X,Y,Z");
		assertEquals(3, config.getExpensiveStrategySet().size());
	}
}
