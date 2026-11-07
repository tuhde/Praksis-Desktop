// SPDX-License-Identifier: Apache-2.0
package fake;

/** A class that the test also puts into a jar, to see which of the two a loader takes. */
public final class Shared {
  private Shared() {}

  public static String who() {
    return "parent";
  }
}
