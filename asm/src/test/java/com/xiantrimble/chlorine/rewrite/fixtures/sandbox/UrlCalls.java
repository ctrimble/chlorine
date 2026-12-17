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

import java.net.MalformedURLException;
import java.net.URL;
import java.util.function.Supplier;

/** Makes a URL for a protocol that only a stream handler factory knows. */
public class UrlCalls implements Supplier<URL> {
  @Override
  public URL get() {
    try {
      return new URL("label:inside");
    } catch (MalformedURLException e) {
      throw new IllegalStateException(e);
    }
  }
}
