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
package org.example.agent.subject;

/** The replacements the rules in ClassRedirectorTest send calls to. */
public class Replacements {
  public static String name(Base base) {
    return "replaced " + base.getClass().getSimpleName();
  }

  public static Thing thing(String label) {
    return new Thing("made " + label);
  }

  public static String original() {
    return "replaced";
  }
}
