package org.matsim.contrib.common.util;

import java.util.function.Supplier;

import com.google.common.base.VerifyException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.matsim.core.config.ConfigGroup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReflectiveConfigGroupWithConfigurableParameterSetsTest {

	@Test
	void createsAddsAndRemovesMultipleParameterSets() {
		var config = new TestConfigGroup();
		config.addMultiDefinition("multi", () -> new ConfigGroup("multi"));
		var first = config.createParameterSet("multi");
		var second = config.createParameterSet("multi");

		assertThat(first).isNotSameAs(second);
		assertThat(first.getName()).isEqualTo("multi");
		config.addParameterSet(first);
		config.addParameterSet(second);
		assertThat(config.getParameterSets("multi").toArray(ConfigGroup[]::new)).containsExactly(first, second);

		assertThat(config.removeParameterSet(first)).isTrue();
		assertThat(config.getParameterSets("multi").toArray(ConfigGroup[]::new)).containsExactly(second);
		assertThat(config.removeParameterSet(first)).isFalse();
		assertThat(config.removeParameterSet(second)).isTrue();
		assertThat(config.getParameterSets("multi")).isEmpty();
	}

	@Test
	void preservesSingleParameterSetLifecycleAlongsideMultipleSets() {
		var config = new TestConfigGroup();
		config.defineSingle("single", () -> new ConfigGroup("single"));
		config.addMultiDefinition("multi", () -> new ConfigGroup("multi"));
		var single = config.createParameterSet("single");
		var multi = config.createParameterSet("multi");
		config.addParameterSet(single);
		config.addParameterSet(multi);

		assertThat(config.single).isSameAs(single);
		assertThatThrownBy(() -> config.addParameterSet(config.createParameterSet("single")))
			.isInstanceOf(IllegalStateException.class);
		assertThat(config.removeParameterSet(new ConfigGroup("single"))).isFalse();
		assertThat(config.single).isSameAs(single);
		assertThat(config.removeParameterSet(single)).isTrue();
		assertThat(config.single).isNull();
		assertThat(config.getParameterSets("single")).isEmpty();

		var replacement = config.createParameterSet("single");
		config.addParameterSet(replacement);
		assertThat(config.single).isSameAs(replacement);
		assertThat(config.getParameterSets("single").toArray(ConfigGroup[]::new)).containsExactly(replacement);
		assertThat(config.getParameterSets("multi").toArray(ConfigGroup[]::new)).containsExactly(multi);
	}

	@ParameterizedTest
	@CsvSource({ "false, false", "false, true", "true, false", "true, true" })
	void rejectsDuplicateDefinitionsWithoutReplacingTheOriginal(boolean originalMulti, boolean duplicateMulti) {
		var config = new TestConfigGroup();
		var original = new ConfigGroup("type");
		config.define("type", () -> original, originalMulti);

		assertThatThrownBy(() -> config.define("type", () -> new ConfigGroup("type"), duplicateMulti))
			.isInstanceOf(IllegalStateException.class);
		assertThat(config.createParameterSet("type")).isSameAs(original);
	}

	@Test
	void rejectsUnsupportedParameterSetTypes() {
		var config = new TestConfigGroup();
		assertThatThrownBy(() -> config.createParameterSet("unknown"))
			.isInstanceOf(NullPointerException.class).hasMessageContaining("Unsupported parameter set type");
		assertThatThrownBy(() -> config.addParameterSet(new ConfigGroup("unknown")))
			.isInstanceOf(NullPointerException.class).hasMessageContaining("Unsupported parameter set type");
		assertThatThrownBy(() -> config.removeParameterSet(new ConfigGroup("unknown")))
			.isInstanceOf(NullPointerException.class).hasMessageContaining("Unsupported parameter set type");
	}

	@ParameterizedTest
	@CsvSource({ "false", "true" })
	void rejectsCreatorsReturningTheWrongType(boolean multi) {
		var config = new TestConfigGroup();
		config.define("expected", () -> new ConfigGroup("wrong"), multi);
		assertThatThrownBy(() -> config.createParameterSet("expected"))
			.isInstanceOf(VerifyException.class).hasMessageContaining("instead of (expected)");
	}

	@ParameterizedTest
	@CsvSource({ "false", "true" })
	void rejectsCreatorsReturningNull(boolean multi) {
		var config = new TestConfigGroup();
		config.define("type", () -> null, multi);
		assertThatThrownBy(() -> config.createParameterSet("type")).isInstanceOf(NullPointerException.class);
	}

	@ParameterizedTest
	@CsvSource({ "false", "true" })
	void rejectsAddingParameterSetsAfterLocking(boolean multi) {
		var config = new TestConfigGroup();
		config.define("type", () -> new ConfigGroup("type"), multi);
		var set = config.createParameterSet("type");
		config.setLocked();

		assertThatThrownBy(() -> config.addParameterSet(set)).isInstanceOf(RuntimeException.class);
		assertThat(config.getParameterSets("type")).isEmpty();
		assertThat(config.single).isNull();
	}

	private static class TestConfigGroup extends ReflectiveConfigGroupWithConfigurableParameterSets {
		private ConfigGroup single;

		TestConfigGroup() {
			super("test");
		}

		void defineSingle(String type, Supplier<ConfigGroup> creator) {
			addDefinition(type, creator, () -> single, set -> single = set);
		}

		void define(String type, Supplier<ConfigGroup> creator, boolean multi) {
			if (multi) {
				addMultiDefinition(type, creator);
			} else {
				defineSingle(type, creator);
			}
		}
	}
}
