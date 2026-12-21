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

import java.util.function.Function;
import java.util.function.Supplier;

/** Calls the redirected members in the ways javac compiles them. */
public class Caller {
  public static String virtualCall() {
    Base base = new Sub();
    return base.name();
  }

  public static String constructor(boolean flag) {
    return new Thing(flag ? "a" : "b").toString();
  }

  public static String nestedConstructor() {
    return new Thing(new Thing("inner").toString()).toString();
  }

  public static String methodReference() {
    Supplier<String> supplier = Statics::original;
    return supplier.get();
  }

  public static String constructorReference() {
    Function<String, Thing> factory = Thing::new;
    return factory.apply("ref").toString();
  }

  public static String untouched() {
    return new Sub().toString().isEmpty() ? "empty" : "untouched";
  }
}
