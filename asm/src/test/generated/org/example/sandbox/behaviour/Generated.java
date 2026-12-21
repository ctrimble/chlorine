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
package org.example.sandbox.behaviour;

/** Has a method that shares its name and descriptor with sealed JDK methods. */
public class Generated {
  public boolean on;

  public void setAccessible(boolean on) {
    this.on = on;
  }

  public static Generated make() {
    Generated generated = new Generated();
    generated.setAccessible(true);
    return generated;
  }
}
