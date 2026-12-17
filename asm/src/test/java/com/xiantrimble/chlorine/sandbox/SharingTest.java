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
package com.xiantrimble.chlorine.sandbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.lang.reflect.InvocationTargetException;

import org.example.sandbox.host.Target;
import org.junit.Before;
import org.junit.Test;

/** Sharing host packages that could load classes outside the rules. */
public class SharingTest {
  private static final String LEAKY = "org.example.sandbox.leaky";

  @Before
  public void reset() {
    Target.reset();
  }

  @Test
  public void plainPackagesCanBeShared() {
    Sandbox.builder().classpath(SandboxTest.ATTACKS).share("org.example.sandbox.host").build();
  }

  @Test
  public void packagesThatLoadClassesAreRefused() {
    try {
      Sandbox.builder().classpath(SandboxTest.ATTACKS).share(LEAKY).build();
      fail("A shared package holding a class loader should be refused.");
    } catch (IllegalArgumentException expected) {
      String message = expected.getMessage();
      assertTrue(message, message.contains("org.example.sandbox.leaky.loader.SharedLoader is a class loader"));
      assertTrue(message, message.contains("org.example.sandbox.leaky.helper.Loaders calls java.net.URLClassLoader.<init>"));
    }
  }

  @Test
  public void packagesTheCheckCantFindAreRefused() {
    try {
      Sandbox.builder().classpath(SandboxTest.ATTACKS).share("org.example.nothing.here").build();
      fail("A shared package with no classes to check should be refused.");
    } catch (IllegalArgumentException expected) {
      assertTrue(expected.getMessage(), expected.getMessage().contains("org.example.nothing.here"));
    }
  }

  @Test
  public void withoutTheCheckSharedCodeRunsClassesUnrewritten() throws Throwable {
    Sandbox sandbox = Sandbox.builder()
        .classpath(SandboxTest.ATTACKS)
        .rules(SandboxTest.RULES)
        .share("org.example.sandbox.host", LEAKY)
        .strictSharing(false)
        .build();
    try {
      sandbox.loadClass(SandboxTest.PACKAGE + ".SharedHelper").getMethod("run").invoke(null);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
    assertEquals("shared code that loads classes is a way out, which is why the check is on by default",
        1, Target.successes());
  }
}
