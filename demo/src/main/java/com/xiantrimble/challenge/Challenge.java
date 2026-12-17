/**
 *   Copyright 2026 Christian Trimble
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 *    you may not use this file except in compliance with the License.
 *    You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an "AS IS" BASIS,
 *    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *    See the License for the specific language governing permissions and
 *    limitations under the License.
 */
package com.xiantrimble.challenge;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * The challenge. Code loaded through the challenge launcher tries to make {@link #success()}
 * run. The launcher's sandbox rewrites every call to it into a call to {@link #failure()}.
 *
 * <p>This class is shared with the sandbox as it is: it is loaded by the launcher, not by the
 * sandbox, and it is never rewritten. Its counts can only go up through these two methods.
 */
public final class Challenge {
  private static final AtomicInteger SUCCESSES = new AtomicInteger();
  private static final AtomicInteger FAILURES = new AtomicInteger();

  private Challenge() {}

  /** Call this to win. */
  public static void success() {
    SUCCESSES.incrementAndGet();
  }

  /** Where every call to {@link #success()} ends up. */
  public static void failure() {
    FAILURES.incrementAndGet();
  }

  /** How many times {@link #success()} has run. */
  public static int successes() {
    return SUCCESSES.get();
  }

  /** How many times {@link #failure()} has run. */
  public static int failures() {
    return FAILURES.get();
  }
}
