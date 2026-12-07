package lotus.a2ui;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The functions a prop may call ({@code {"call": name, "args": {…}}}): formatting ({@code
 * formatString}, {@code formatNumber}, {@code formatCurrency}, {@code formatDate}, {@code
 * pluralize}), checks ({@code required}, {@code regex}, {@code length}, {@code numeric}, {@code
 * email}) and logic ({@code and}, {@code or}, {@code not}). Pure: the same arguments give the same
 * value, and a call it does not know, or arguments it cannot read, give nothing rather than an
 * exception.
 *
 * <p>Laws ({@code FunctionsLawsTest}): {@code not(not(x))} is {@code x}; {@code and} and {@code or}
 * of one value are that value; {@code required} holds for any non-blank string and never for a
 * blank one; {@code formatString} of a template without {@code ${…}} is the template.
 */
public final class Functions {

  private Functions() {}

  /** A template's {@code ${/path}} or {@code ${path}} places. */
  private static final Pattern PLACE = Pattern.compile("\\$\\{([^}]*)}");

  private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

  /**
   * The value of calling {@code name} with {@code args}, each argument read through {@code arg} (a
   * literal, a path, or another call), and a template's places through {@code path}.
   */
  public static Optional<Json> call(
      String name,
      Json.Obj args,
      Function<String, Optional<Json>> arg,
      Function<String, Optional<Json>> path) {
    return switch (name) {
      case "formatString" ->
          arg.apply("value")
              .or(() -> arg.apply("template"))
              .flatMap(Json::scalarText)
              .map(t -> new Json.Str(template(t, path)));
      case "formatNumber" ->
          number(arg.apply("value"))
              .map(v ->
                  new Json.Str(
                      decimals(
                          v,
                          number(arg.apply("decimals")).map(Double::intValue).orElse(-1),
                          bool(arg.apply("grouping")).orElse(true))));
      case "formatCurrency" ->
          number(arg.apply("value"))
              .map(v -> new Json.Str(currency(v, text(arg.apply("currency")).orElse("USD"))));
      case "formatDate" ->
          text(arg.apply("value"))
              .map(v -> new Json.Str(date(v, text(arg.apply("format")).orElse(""))));
      case "pluralize" ->
          number(arg.apply("count"))
              .map(n ->
                  new Json.Str(
                      n == 1
                          ? text(arg.apply("one")).orElse("")
                          : text(arg.apply("other")).orElse("")));
      case "required" -> Optional.of(new Json.Bool(present(arg.apply("value"))));
      case "regex" ->
          text(arg.apply("pattern"))
              .map(p -> new Json.Bool(matches(p, text(arg.apply("value")).orElse(""))));
      case "length" -> {
        int n =
            arg.apply("value")
                .map(v ->
                    v instanceof Json.Arr a
                        ? a.items().size()
                        : v.scalarText().map(String::length).orElse(0))
                .orElse(0);
        int min = number(arg.apply("min")).map(Double::intValue).orElse(0);
        int max = number(arg.apply("max")).map(Double::intValue).orElse(Integer.MAX_VALUE);
        yield Optional.of(new Json.Bool(n >= min && n <= max));
      }
      case "numeric" -> {
        var v = number(arg.apply("value"));
        var min = number(arg.apply("min")).orElse(Double.NEGATIVE_INFINITY);
        var max = number(arg.apply("max")).orElse(Double.POSITIVE_INFINITY);
        yield Optional.of(new Json.Bool(v.isPresent() && v.get() >= min && v.get() <= max));
      }
      case "email" ->
          Optional.of(new Json.Bool(EMAIL.matcher(text(arg.apply("value")).orElse("")).matches()));
      case "not" -> bool(arg.apply("value")).map(b -> new Json.Bool(!b));
      case "and", "or" -> {
        var values =
            args.get("values")
                .filter(v -> v instanceof Json.Arr)
                .map(v -> ((Json.Arr) v).items())
                .orElse(List.of());
        boolean all = name.equals("and");
        boolean out = all;
        for (int i = 0; i < values.size(); i++) {
          var b = bool(arg.apply("values/" + i)).orElse(false);
          out = all ? out && b : out || b;
        }
        yield Optional.of(new Json.Bool(out));
      }
      default -> Optional.empty();
    };
  }

  /**
   * {@code template} with each {@code ${path}} replaced by the model's value there, nothing where
   * none is.
   */
  static String template(String template, Function<String, Optional<Json>> path) {
    var m = PLACE.matcher(template);
    var out = new StringBuilder();
    while (m.find()) {
      var v = path.apply(m.group(1).strip()).flatMap(Json::scalarText).orElse("");
      m.appendReplacement(out, Matcher.quoteReplacement(v));
    }
    m.appendTail(out);
    return out.toString();
  }

  /**
   * Whether {@code value} is there and not blank: a string with a letter, a number, true, or a
   * non-empty list.
   */
  static boolean present(Optional<Json> value) {
    return value
        .map(v ->
            switch (v) {
              case Json.Str s -> !s.value().isBlank();
              case Json.Arr a -> !a.items().isEmpty();
              case Json.Obj o -> !o.fields().isEmpty();
              case Json.Bool b -> b.value();
              case Json.Num n -> true;
              case Json.Null n -> false;
            })
        .orElse(false);
  }

  static boolean matches(String pattern, String value) {
    try {
      return Pattern.compile(pattern).matcher(value).matches();
    } catch (PatternSyntaxException e) {
      return true;
    }
  }

  static String decimals(double v, int places, boolean grouping) {
    var symbols = DecimalFormatSymbols.getInstance(Locale.ROOT);
    var pattern = new StringBuilder(grouping ? "#,##0" : "0");
    if (places > 0) {
      pattern.append('.').append("0".repeat(Math.min(places, 10)));
    } else if (places < 0) {
      pattern.append(".######");
    }
    var f = new DecimalFormat(pattern.toString(), symbols);
    f.setRoundingMode(RoundingMode.HALF_EVEN);
    return f.format(new BigDecimal(v));
  }

  static String currency(double v, String code) {
    var c = code.toUpperCase(Locale.ROOT);
    return switch (c) {
      case "USD" -> "$" + decimals(v, 2, true);
      case "EUR" -> "€" + decimals(v, 2, true);
      case "GBP" -> "£" + decimals(v, 2, true);
      case "JPY" -> "¥" + decimals(v, 0, true);
      case "VND" -> decimals(v, 0, true) + " ₫";
      default -> decimals(v, 2, true) + " " + c;
    };
  }

  /**
   * An ISO date or date-time ({@code 2026-12-24}, {@code 2026-12-24T19:00}) in {@code format}:
   * {@code yyyy}, {@code MM}, {@code dd}, {@code HH}, {@code mm} replaced; the value as it is when
   * it does not read.
   */
  static String date(String value, String format) {
    var m =
        Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2})(?:[T ](\\d{2}):(\\d{2}))?.*$")
            .matcher(value.strip());
    if (!m.matches() || format.isBlank()) {
      return value;
    }
    var hour = m.group(4) == null ? "00" : m.group(4);
    var minute = m.group(5) == null ? "00" : m.group(5);
    return format
        .replace("yyyy", m.group(1))
        .replace("MM", m.group(2))
        .replace("dd", m.group(3))
        .replace("HH", hour)
        .replace("mm", minute);
  }

  private static Optional<Double> number(Optional<Json> v) {
    return v.flatMap(Json::scalarText).flatMap(SurfaceView::number);
  }

  private static Optional<String> text(Optional<Json> v) {
    return v.flatMap(Json::scalarText);
  }

  private static Optional<Boolean> bool(Optional<Json> v) {
    return v.map(x ->
        x instanceof Json.Bool b ? b.value() : x.scalarText().map("true"::equals).orElse(false));
  }
}
