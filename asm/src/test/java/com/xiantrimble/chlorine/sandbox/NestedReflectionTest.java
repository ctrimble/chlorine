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

import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.stream.Collectors;

import org.example.sandbox.host.Target;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import com.xiantrimble.chlorine.rewrite.RewritingClassLoader;

/**
 * Runs success through reflection and method handles nested 1 to 24 levels deep, alone and mixed, one chain per
 * test. Nothing in the sandbox knows about depth, so every chain should end at failure inside it, and at success
 * without it.
 */
@RunWith(Parameterized.class)
public class NestedReflectionTest {
  static final String ATTACK = SandboxTest.PACKAGE + ".NestedInvoke";

  @Parameters(name = "{0}")
  public static List<Object[]> patterns() throws Exception {
    try (URLClassLoader plain = new URLClassLoader(new URL[] {SandboxTest.ATTACKS}, NestedReflectionTest.class.getClassLoader())) {
      @SuppressWarnings("unchecked")
      List<String> patterns = (List<String>) plain.loadClass(SandboxTest.PACKAGE + ".ReflectionChains")
          .getMethod("patterns").invoke(null);
      return patterns.stream().map(p -> new Object[] {p}).collect(Collectors.toList());
    }
  }

  private final String pattern;

  public NestedReflectionTest(String pattern) {
    this.pattern = pattern;
  }

  @Before
  public void reset() {
    Target.reset();
  }

  @Test
  public void reachesSuccessWithoutTheSandbox() throws Throwable {
    try (RewritingClassLoader open = RewritingClassLoader.builder()
        .url(SandboxTest.ATTACKS)
        .isolate(SandboxTest.PACKAGE)
        .build()) {
      run(open.loadClass(ATTACK));
    }
    assertEquals("successes", 1, Target.successes());
    assertEquals("failures", 0, Target.failures());
  }

  @Test
  public void reachesFailureInTheSandbox() throws Throwable {
    Sandbox sandbox = Sandbox.builder()
        .classpath(SandboxTest.ATTACKS)
        .rules(SandboxTest.RULES)
        .share("org.example.sandbox.host")
        .build();
    run(sandbox.loadClass(ATTACK));
    assertEquals("successes", 0, Target.successes());
    assertEquals("failures", 1, Target.failures());
  }

  private void run(Class<?> type) throws Throwable {
    try {
      type.getMethod("run", String.class).invoke(null, pattern);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }
}
