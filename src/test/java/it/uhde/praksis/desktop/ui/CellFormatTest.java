// SPDX-License-Identifier: Apache-2.0
package it.uhde.praksis.desktop.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneId;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class CellFormatTest {
  private static String f(Object value, String format) {
    return CellFormat.format(value, format, Locale.ENGLISH, ZoneId.of("UTC"));
  }

  @Test
  void valuesAreShownTheWayTheColumnAsks() {
    assertThat(f("hello", null)).isEqualTo("hello");
    assertThat(f(12L, "text")).isEqualTo("12");
    assertThat(f(null, "number")).isEmpty();
    assertThat(f(1234567L, "number")).isEqualTo("1,234,567");
    assertThat(f("2026-01-31T10:20:30Z", "datetime")).contains("Jan 31, 2026").contains("10:20:30");
    assertThat(f("2026-01-31T10:20:30Z", "date")).isEqualTo("Jan 31, 2026");
    assertThat(f(512L, "bytes")).isEqualTo("512 B");
    assertThat(f(1536L, "bytes")).isEqualTo("1.5 KB");
    assertThat(f(5L * 1024 * 1024, "bytes")).isEqualTo("5 MB");
  }

  @Test
  void whatDoesNotFitTheFormatIsShownAsItIs() {
    assertThat(f("not a time", "datetime")).isEqualTo("not a time");
    assertThat(f("x", "number")).isEqualTo("x");
    assertThat(f("x", "bytes")).isEqualTo("x");
    assertThat(f(3L, "unknown-format")).isEqualTo("3");
  }
}
