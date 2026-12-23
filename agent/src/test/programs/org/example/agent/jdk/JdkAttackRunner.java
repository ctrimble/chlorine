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
package org.example.agent.jdk;

import java.nio.file.Path;

/** Runs each attack named after the programs directory and prints what it returned. */
public class JdkAttackRunner {
  public static void main(String[] args) {
    Path programs = Path.of(args[0]);
    for (int i = 1; i < args.length; i++) {
      String result;
      try {
        result = String.valueOf(JdkAttacks.run(args[i], programs));
      } catch (Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        result = "threw " + t;
      }
      System.out.println("RESULT " + args[i] + " " + result.replace('\n', ' '));
    }
  }
}
