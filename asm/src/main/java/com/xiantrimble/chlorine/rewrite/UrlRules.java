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
package com.xiantrimble.chlorine.rewrite;

import java.net.URL;
import java.net.URLStreamHandler;

import com.xiantrimble.chlorine.URLFactory;

/**
 * Redirects every {@code new URL(...)} to {@link URLFactory}, so rewritten code gets its URL
 * stream handlers from the factory instead of the JVM-wide handler table.
 */
public final class UrlRules {
  private UrlRules() {}

  public static RuleSet urlFactory() {
    try {
      return RuleSet.builder()
          .redirect(URL.class.getConstructor(String.class),
              URLFactory.class.getMethod("newURL", String.class))
          .redirect(URL.class.getConstructor(URL.class, String.class),
              URLFactory.class.getMethod("newURL", URL.class, String.class))
          .redirect(URL.class.getConstructor(URL.class, String.class, URLStreamHandler.class),
              URLFactory.class.getMethod("newURL", URL.class, String.class, URLStreamHandler.class))
          .redirect(URL.class.getConstructor(String.class, String.class, String.class),
              URLFactory.class.getMethod("newURL", String.class, String.class, String.class))
          .redirect(URL.class.getConstructor(String.class, String.class, int.class, String.class),
              URLFactory.class.getMethod("newURL", String.class, String.class, int.class, String.class))
          .redirect(URL.class.getConstructor(String.class, String.class, int.class, String.class, URLStreamHandler.class),
              URLFactory.class.getMethod("newURL", String.class, String.class, int.class, String.class, URLStreamHandler.class))
          .build();
    } catch (NoSuchMethodException e) {
      throw new IllegalStateException(e);
    }
  }
}
