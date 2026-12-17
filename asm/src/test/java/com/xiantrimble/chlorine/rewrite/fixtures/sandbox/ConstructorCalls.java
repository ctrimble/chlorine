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
package com.xiantrimble.chlorine.rewrite.fixtures.sandbox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import com.xiantrimble.chlorine.rewrite.fixtures.host.Box;

public class ConstructorCalls implements Supplier<List<Box>> {
  private boolean flag = true;
  private int count = 7;

  @Override
  public List<Box> get() {
    List<Box> boxes = new ArrayList<>();
    boxes.add(new Box("plain"));
    boxes.add(new Box(flag ? "branch-a" : "branch-b"));
    boxes.add(new Box("concat-" + count));
    boxes.add(new Box(new Box("inner").contents() + "-outer"));
    new Box("discarded");
    return boxes;
  }
}
