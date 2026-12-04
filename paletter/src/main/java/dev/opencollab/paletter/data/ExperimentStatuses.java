package dev.opencollab.paletter.data;

import dev.opencollab.paletter.annotation.Internal;
import org.checkerframework.checker.nullness.qual.NonNull;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

/**
 * The experiment toggles of a {@link DataVersion}, as the Bedrock Dedicated Server build its data was captured from
 * reports them:
 * <ul>
 *     <li><b>always on</b>: start game lists the toggle for a world without any experiment (1.26.70 previews:
 *     {@code data_driven_vanilla_blocks_and_items}). Its content is part of the version's data; a server sends it to
 *     every client;</li>
 *     <li><b>current</b>: a world can enable the toggle, and start game lists it then. These are the toggles a server
 *     may choose to send;</li>
 *     <li><b>retired</b>: BDS still accepts the toggle in a world, but no longer lists it in start game: it does nothing.
 *     Never sent.</li>
 * </ul>
 * A toggle the version's capture does not name at all is none of these. See {@code Paletter#experimentStatuses} and
 * {@code Palette#sentExperiments}.
 *
 * @since 1.0.0
 */
public final class ExperimentStatuses {
    private final List<String> alwaysOn;
    private final List<String> current;
    private final List<String> retired;

    private ExperimentStatuses(Collection<String> alwaysOn, Collection<String> current, Collection<String> retired) {
        this.alwaysOn = List.copyOf(new TreeSet<>(alwaysOn));
        this.current = List.copyOf(new TreeSet<>(current));
        this.retired = List.copyOf(new TreeSet<>(retired));
        TreeSet<String> all = new TreeSet<>(this.alwaysOn);
        all.addAll(this.current);
        all.addAll(this.retired);
        if (all.size() != this.alwaysOn.size() + this.current.size() + this.retired.size()) {
            throw new IllegalArgumentException("A toggle has two statuses: always on " + this.alwaysOn + ", current " + this.current
                + ", retired " + this.retired);
        }
    }

    /**
     * Creates the statuses of a version.
     *
     * @param alwaysOn the toggles start game lists without any experiment
     * @param current the toggles a world can enable
     * @param retired the toggles that do nothing
     * @return the statuses
     * @throws IllegalArgumentException if a toggle is in two of the lists
     * @hidden
     */
    @Internal
    public static @NonNull ExperimentStatuses of(@NonNull Collection<String> alwaysOn, @NonNull Collection<String> current,
                                                 @NonNull Collection<String> retired) {
        return new ExperimentStatuses(alwaysOn, current, retired);
    }

    /**
     * The toggles that are on without any experiment: a server sends them to every client.
     *
     * @return the toggle ids, sorted; usually empty
     * @since 1.0.0
     */
    public @NonNull List<String> alwaysOn() {
        return alwaysOn;
    }

    /**
     * The toggles a world can enable in this version: the ones a server may choose to send.
     *
     * @return the toggle ids, sorted
     * @since 1.0.0
     */
    public @NonNull List<String> current() {
        return current;
    }

    /**
     * The toggles BDS still accepts but that do nothing in this version. They are never sent.
     *
     * @return the toggle ids, sorted
     * @since 1.0.0
     */
    public @NonNull List<String> retired() {
        return retired;
    }

    /**
     * Tells whether a toggle exists in this version: whether it is always on or current, so sending it means something.
     *
     * @param toggle a toggle id, as BDS names it
     * @return whether the toggle is always on or current; false for a retired or unknown toggle
     * @since 1.0.0
     */
    public boolean exists(@NonNull String toggle) {
        Objects.requireNonNull(toggle, "toggle");
        return alwaysOn.contains(toggle) || current.contains(toggle);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ExperimentStatuses statuses && alwaysOn.equals(statuses.alwaysOn) && current.equals(statuses.current)
            && retired.equals(statuses.retired);
    }

    @Override
    public int hashCode() {
        return Objects.hash(alwaysOn, current, retired);
    }

    @Override
    public String toString() {
        return "ExperimentStatuses[alwaysOn=" + alwaysOn + ", current=" + current + ", retired=" + retired + "]";
    }
}
