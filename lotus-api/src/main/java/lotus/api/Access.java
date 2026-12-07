package lotus.api;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What a screen reader says about a box: its {@link Role}, its name and description, its value, and
 * its state (checked, expanded, selected, disabled, its level), whether changes to it are read as
 * they come, and whether it is hidden from readers with all it holds. Each property is set or
 * unset; a box reads its unset ones from what it is (its role from its handlers and kind, its name
 * from its tooltip or the text inside it).
 *
 * <p>Monoid: {@link #empty()} with {@link #combine}, property by property:
 *
 * <ul>
 *   <li>Associativity: {@code a.combine(b).combine(c).equals(a.combine(b.combine(c)))}
 *   <li>Identity: {@code empty().combine(a).equals(a) && a.combine(empty()).equals(a)}
 *   <li>Right wins: a property {@code b} sets is {@code b}'s in {@code a.combine(b)}; one it leaves
 *       unset is {@code a}'s
 * </ul>
 *
 * <p>Value type: immutable and thread-safe. Every "setter" returns a new value.
 */
public final class Access {

  /** Whether a {@link Role#CHECKBOX}, {@link Role#SWITCH} or {@link Role#RADIO} is on. */
  public enum Checked {
    /** On. */
    ON,
    /** Off. */
    OFF,
    /** Some of what it stands for is on: a checkbox over a group. */
    MIXED
  }

  /** How soon a reader says a change to a box that announces its changes. */
  public enum Politeness {
    /** When the reader has finished what it is saying. */
    POLITE,
    /** At once, cutting in. */
    ASSERTIVE
  }

  private static final Access EMPTY =
      new Access(null, null, null, null, null, null, null, null, null, null, null);

  private final Role role;
  private final String label;
  private final String description;
  private final String value;
  private final Checked checked;
  private final Boolean expanded;
  private final Boolean selected;
  private final Boolean disabled;
  private final Integer level;
  private final Politeness live;
  private final Boolean hidden;

  private Access(
      Role role,
      String label,
      String description,
      String value,
      Checked checked,
      Boolean expanded,
      Boolean selected,
      Boolean disabled,
      Integer level,
      Politeness live,
      Boolean hidden) {
    this.role = role;
    this.label = label;
    this.description = description;
    this.value = value;
    this.checked = checked;
    this.expanded = expanded;
    this.selected = selected;
    this.disabled = disabled;
    this.level = level;
    this.live = live;
    this.hidden = hidden;
  }

  /** No property set; the identity of {@link #combine}. */
  public static Access empty() {
    return EMPTY;
  }

  /** Only {@code role} set. */
  public static Access of(Role role) {
    return EMPTY.role(role);
  }

  /** The properties {@code other} sets over this value's. */
  public Access combine(Access other) {
    Objects.requireNonNull(other, "other");
    if (other == EMPTY) {
      return this;
    }
    if (this == EMPTY) {
      return other;
    }
    return new Access(
        pick(role, other.role),
        pick(label, other.label),
        pick(description, other.description),
        pick(value, other.value),
        pick(checked, other.checked),
        pick(expanded, other.expanded),
        pick(selected, other.selected),
        pick(disabled, other.disabled),
        pick(level, other.level),
        pick(live, other.live),
        pick(hidden, other.hidden));
  }

  private static <T> T pick(T left, T right) {
    return right != null ? right : left;
  }

  /** Whether no property is set. */
  public boolean isEmpty() {
    return equals(EMPTY);
  }

  /** This value with {@code role}. */
  public Access role(Role role) {
    Objects.requireNonNull(role, "role");
    return new Access(
        role,
        label,
        description,
        value,
        checked,
        expanded,
        selected,
        disabled,
        level,
        live,
        hidden);
  }

  /** This value named {@code text}, what a reader says first; blank text sets none. */
  public Access label(String text) {
    Objects.requireNonNull(text, "label");
    return text.isBlank()
        ? this
        : new Access(
            role,
            text.strip(),
            description,
            value,
            checked,
            expanded,
            selected,
            disabled,
            level,
            live,
            hidden);
  }

  /** This value with {@code text} as its description, said after its name; blank text sets none. */
  public Access description(String text) {
    Objects.requireNonNull(text, "description");
    return text.isBlank()
        ? this
        : new Access(
            role,
            label,
            text.strip(),
            value,
            checked,
            expanded,
            selected,
            disabled,
            level,
            live,
            hidden);
  }

  /**
   * This value with {@code text} as its value: a slider's number, a progress's share, a picked
   * option.
   */
  public Access value(String text) {
    Objects.requireNonNull(text, "value");
    return new Access(
        role, label, description, text, checked, expanded, selected, disabled, level, live, hidden);
  }

  /** This value checked as {@code state}. */
  public Access checked(Checked state) {
    Objects.requireNonNull(state, "checked");
    return new Access(
        role, label, description, value, state, expanded, selected, disabled, level, live, hidden);
  }

  /** This value checked on or off. */
  public Access checked(boolean on) {
    return checked(on ? Checked.ON : Checked.OFF);
  }

  /** This value open ({@code true}) or closed: a tree row, a disclosure, a menu button. */
  public Access expanded(boolean open) {
    return new Access(
        role, label, description, value, checked, open, selected, disabled, level, live, hidden);
  }

  /** This value picked or not: a tab, a list row. */
  public Access selected(boolean on) {
    return new Access(
        role, label, description, value, checked, expanded, on, disabled, level, live, hidden);
  }

  /** This value turned off ({@code true}): shown, but it does nothing now. */
  public Access disabled(boolean off) {
    return new Access(
        role, label, description, value, checked, expanded, selected, off, level, live, hidden);
  }

  /**
   * This value at {@code depth}: a heading's level or a tree row's depth, from 1.
   *
   * @throws IllegalArgumentException if {@code depth} is less than 1
   */
  public Access level(int depth) {
    if (depth < 1) {
      throw new IllegalArgumentException("a level starts at 1, got " + depth);
    }
    return new Access(
        role,
        label,
        description,
        value,
        checked,
        expanded,
        selected,
        disabled,
        depth,
        live,
        hidden);
  }

  /** This value with its changes read as they come, {@code how} soon. */
  public Access live(Politeness how) {
    Objects.requireNonNull(how, "live");
    return new Access(
        role, label, description, value, checked, expanded, selected, disabled, level, how, hidden);
  }

  /** This value hidden from readers ({@code true}), with all the box holds. */
  public Access hidden(boolean off) {
    return new Access(
        role, label, description, value, checked, expanded, selected, disabled, level, live, off);
  }

  /** The role, if set. */
  public Optional<Role> role() {
    return Optional.ofNullable(role);
  }

  /** The name, if set. */
  public Optional<String> label() {
    return Optional.ofNullable(label);
  }

  /** The description, if set. */
  public Optional<String> description() {
    return Optional.ofNullable(description);
  }

  /** The value, if set. */
  public Optional<String> value() {
    return Optional.ofNullable(value);
  }

  /** Whether it is checked, if set. */
  public Optional<Checked> checked() {
    return Optional.ofNullable(checked);
  }

  /** Whether it is open, if set. */
  public Optional<Boolean> expanded() {
    return Optional.ofNullable(expanded);
  }

  /** Whether it is picked, if set. */
  public Optional<Boolean> selected() {
    return Optional.ofNullable(selected);
  }

  /** Whether it is turned off, if set. */
  public Optional<Boolean> disabled() {
    return Optional.ofNullable(disabled);
  }

  /** Its level, if set. */
  public OptionalInt level() {
    return level == null ? OptionalInt.empty() : OptionalInt.of(level);
  }

  /** How soon its changes are read, if they are. */
  public Optional<Politeness> live() {
    return Optional.ofNullable(live);
  }

  /** Whether it is hidden from readers, with all it holds; unset is shown. */
  public boolean hidden() {
    return Boolean.TRUE.equals(hidden);
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof Access a
        && role == a.role
        && Objects.equals(label, a.label)
        && Objects.equals(description, a.description)
        && Objects.equals(value, a.value)
        && checked == a.checked
        && Objects.equals(expanded, a.expanded)
        && Objects.equals(selected, a.selected)
        && Objects.equals(disabled, a.disabled)
        && Objects.equals(level, a.level)
        && live == a.live
        && Objects.equals(hidden, a.hidden);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        role,
        label,
        description,
        value,
        checked,
        expanded,
        selected,
        disabled,
        level,
        live,
        hidden);
  }

  @Override
  public String toString() {
    var b = new StringBuilder("Access[");
    append(b, "role", role);
    append(b, "label", label);
    append(b, "description", description);
    append(b, "value", value);
    append(b, "checked", checked);
    append(b, "expanded", expanded);
    append(b, "selected", selected);
    append(b, "disabled", disabled);
    append(b, "level", level);
    append(b, "live", live);
    append(b, "hidden", hidden);
    if (b.charAt(b.length() - 1) == ' ') {
      b.setLength(b.length() - 2);
    }
    return b.append(']').toString();
  }

  private static void append(StringBuilder b, String name, Object value) {
    if (value != null) {
      b.append(name).append('=').append(value).append(", ");
    }
  }
}
