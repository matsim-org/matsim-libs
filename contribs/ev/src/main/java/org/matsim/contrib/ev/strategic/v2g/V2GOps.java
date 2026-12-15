package org.matsim.contrib.ev.strategic.v2g;

import static com.google.common.base.Preconditions.checkNotNull;

import java.io.Serializable;
import java.lang.annotation.Annotation;

import com.google.inject.Binder;
import com.google.inject.multibindings.Multibinder;

public class V2GOps {
    public static V2GOp operator(String operator) {
        return new V2GOpImpl(operator);
    }

    public static void registerV2GOp(Binder binder, String operator) {
        Multibinder.newSetBinder(binder, V2GOp.class).addBinding().toInstance(V2GOps.operator(operator));
    }

    /**
     * This class is based on guava's NamedImpl.
     */
    private static class V2GOpImpl implements V2GOp, Serializable {
        private final String value;

        V2GOpImpl(String value) {
            this.value = checkNotNull(value, "value");
        }

        public String value() {
            return this.value;
        }

        public int hashCode() {
            // This is specified in java.lang.Annotation.
            return (127 * "value".hashCode()) ^ value.hashCode();
        }

        public boolean equals(Object o) {
            if (!(o instanceof V2GOp)) {
                return false;
            }

            V2GOp other = (V2GOp) o;
            return value.equals(other.value());
        }

        public String toString() {
            return "@" + V2GOp.class.getName() + "(value=" + value + ")";
        }

        public Class<? extends Annotation> annotationType() {
            return V2GOp.class;
        }

        private static final long serialVersionUID = 0;
    }
}
