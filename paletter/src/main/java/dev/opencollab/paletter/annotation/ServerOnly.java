package dev.opencollab.paletter.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a component that Bedrock Dedicated Server accepts in a pack but never sends to clients, in the bundled data
 * versions of the range: it has no client effect there. Palettes of those versions leave the component out and add a
 * {@code WARNING} to {@code Palette#report()}; where Bedrock sends it again, the same record is encoded as usual. The range
 * comes from the captures of BDS (the status of the component's protocol windows in {@code data/model/mappings.json}).
 * <p>
 * Without {@link #since()} and {@link #until()} the component is server only in every version: encoding it is no error,
 * and palettes leave it out without a warning.
 *
 * @since 1.0.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ServerOnly {
    /**
     * The start of the range.
     *
     * @return the first data version the component is server only in, e.g. {@code 26.60}; empty if it is from the oldest
     *         captured version or earlier
     */
    String since() default "";

    /**
     * The end of the range.
     *
     * @return the first data version after the range, where Bedrock sends the component again; empty if the range has no end
     */
    String until() default "";
}
