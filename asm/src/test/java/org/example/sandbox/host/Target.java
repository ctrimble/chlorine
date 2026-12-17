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
package org.example.sandbox.host;

import java.util.concurrent.atomic.AtomicInteger;

/** Shared with the sandbox. Sandboxed code tries to call {@link #success}; the rules send it to {@link #failure}. */
public final class Target {
  private static final AtomicInteger successes = new AtomicInteger();
  private static final AtomicInteger failures = new AtomicInteger();

  private Target() {}

  public static void success() {
    successes.incrementAndGet();
  }

  public static void failure() {
    failures.incrementAndGet();
  }

  public static int successes() {
    return successes.get();
  }

  public static int failures() {
    return failures.get();
  }

  public static void reset() {
    successes.set(0);
    failures.set(0);
  }
}
