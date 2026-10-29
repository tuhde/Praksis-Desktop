// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

/** Shows the values of a view the way the {@code format} of a column or field asks. */
final class CellFormat {
  private CellFormat() {}

  /**
   * {@code text} (the default), {@code datetime}, {@code date}, {@code number} or {@code bytes}.
   */
  static String format(Object value, String format, Locale locale, ZoneId zone) {
    if (value == null) {
      return "";
    }
    String how = format == null ? "text" : format;
    try {
      return switch (how) {
        case "datetime" ->
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
                .withLocale(locale)
                .withZone(zone)
                .format(Instant.parse(String.valueOf(value)));
        case "date" ->
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(locale)
                .withZone(zone)
                .format(Instant.parse(String.valueOf(value)));
        case "number" ->
            value instanceof Number n
                ? NumberFormat.getInstance(locale).format(n)
                : String.valueOf(value);
        case "bytes" ->
            value instanceof Number n ? size(n.doubleValue(), locale) : String.valueOf(value);
        default -> String.valueOf(value);
      };
    } catch (java.time.DateTimeException e) {
      return String.valueOf(value); // not a time after all: show what there is
    }
  }

  static String format(Object value, String format) {
    return format(value, format, Locale.getDefault(), ZoneId.systemDefault());
  }

  private static String size(double bytes, Locale locale) {
    String[] units = {"B", "KB", "MB", "GB", "TB"};
    int unit = 0;
    while (bytes >= 1024 && unit < units.length - 1) {
      bytes /= 1024;
      unit++;
    }
    NumberFormat number = NumberFormat.getInstance(locale);
    number.setMaximumFractionDigits(unit == 0 ? 0 : 1);
    return number.format(bytes) + " " + units[unit];
  }
}
