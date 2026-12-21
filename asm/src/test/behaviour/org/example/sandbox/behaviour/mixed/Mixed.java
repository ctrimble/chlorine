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
package org.example.sandbox.behaviour.mixed;

interface Base {
  default String m() {
    return "Base.m";
  }
}

interface Special extends Base {
  default String m() {
    return "Special.m";
  }
}

/** The JVM resolves m() to Special.m, the maximally-specific one, whatever order these are listed in. */
class BaseFirst implements Base, Special {}

class SpecialFirst implements Special, Base {}

public class Mixed {
  public static String baseFirst() {
    return new BaseFirst().m();
  }

  public static String specialFirst() {
    return new SpecialFirst().m();
  }

  public static String replaced(Special special) {
    return "replaced";
  }
}
