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
package com.xiantrimble.chlorine.rewrite.fixtures.host;

public class Box {
  private final String contents;
  private final boolean fromFactory;

  public Box(String contents) {
    this(contents, false);
  }

  Box(String contents, boolean fromFactory) {
    this.contents = contents;
    this.fromFactory = fromFactory;
  }

  public String contents() {
    return contents;
  }

  public boolean fromFactory() {
    return fromFactory;
  }
}
