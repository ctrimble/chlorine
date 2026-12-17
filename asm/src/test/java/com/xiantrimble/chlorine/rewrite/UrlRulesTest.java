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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.function.Supplier;

import org.junit.After;
import org.junit.Test;

import com.xiantrimble.chlorine.URLFactory;
import com.xiantrimble.chlorine.rewrite.fixtures.host.Target;

public class UrlRulesTest {
  private static final String CALLS = "com.xiantrimble.chlorine.rewrite.fixtures.sandbox.UrlCalls";
  private static final URLStreamHandler LABEL = new URLStreamHandler() {
    @Override
    protected URLConnection openConnection(URL url) {
      throw new UnsupportedOperationException();
    }
  };

  @After
  public void clearFactory() {
    URLFactory.setURLStreamHandlerFactory(null);
  }

  @Test
  public void rewrittenCodeGetsHandlersFromTheFactory() throws Exception {
    URLFactory.setURLStreamHandlerFactory(protocol -> "label".equals(protocol) ? LABEL : null);
    URL url = urlFrom(UrlRules.urlFactory());
    assertEquals("label", url.getProtocol());
    assertEquals("inside", url.getPath());
  }

  @Test
  public void plainCodeDoesNotKnowTheProtocol() throws Exception {
    URLFactory.setURLStreamHandlerFactory(protocol -> "label".equals(protocol) ? LABEL : null);
    try {
      urlFrom(RuleSet.EMPTY);
      fail("Without the rules, new URL(\"label:...\") should not find a handler.");
    } catch (IllegalStateException expected) {
      assertSame(java.net.MalformedURLException.class, expected.getCause().getClass());
    }
  }

  @SuppressWarnings("unchecked")
  private static URL urlFrom(RuleSet rules) throws Exception {
    URL classes = Target.class.getProtectionDomain().getCodeSource().getLocation();
    try (RewritingClassLoader loader = RewritingClassLoader.builder()
        .url(classes)
        .isolate("com.xiantrimble.chlorine.rewrite.fixtures.sandbox")
        .rules(rules)
        .build()) {
      return ((Supplier<URL>) loader.loadClass(CALLS).getDeclaredConstructor().newInstance()).get();
    }
  }
}
