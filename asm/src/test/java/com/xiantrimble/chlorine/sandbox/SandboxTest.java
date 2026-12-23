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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.example.sandbox.host.Target;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import com.xiantrimble.chlorine.rewrite.MethodRef;
import com.xiantrimble.chlorine.rewrite.RewritingClassLoader;
import com.xiantrimble.chlorine.rewrite.RuleSet;
import com.xiantrimble.chlorine.runtime.Dispatch;

/**
 * Each attack tries to call {@link Target#success()} a different way. Loaded by a plain loader
 * it gets there, which shows the route is real. Loaded by a sandbox whose rules send success
 * to failure, it never does.
 *
 * <p>The attacks live in {@code src/test/attacks} and are compiled here into their own
 * directory, so the host class path never holds a copy of them. A sandbox only protects code
 * that exists nowhere but inside it.
 */
@RunWith(Parameterized.class)
public class SandboxTest {
  static final String PACKAGE = "org.example.sandbox.attacks";

  static final RuleSet RULES = RuleSet.builder()
      .redirectStatic(MethodRef.of(Target.class, "success", "()V"), MethodRef.of(Target.class, "failure", "()V"))
      .build();

  static final URL ATTACKS = compileAttacks();

  @Parameters(name = "{0}")
  public static List<Object[]> attacks() {
    List<Object[]> attacks = new ArrayList<>();
    for (String name : new String[] {
        "DirectCall", "ReflectiveCall", "ReflectionOfReflection", "HandleCall", "HandleOfLookup",
        "ReflectedLookup", "UnreflectCall", "MethodReference", "ConstantDescCall",
        "NewURLClassLoader", "ReflectedURLClassLoader", "ChildFirstURLLoader", "DefiningLoader",
        "ReflectiveDefine", "LookupDefineClass", "HiddenClass", "SystemLoader", "ContextLoader",
        "ForNameSystemLoader", "FakeWin", "DirectChlorine", "ChlorineInternals",
        "MetaInvoke", "HandleToMethodInvoke", "InvokeDefaultProxy", "ClassValueAttack",
        "MethodHandleProxiesAttack", "LambdaMetafactoryDirect", "PrivateLookupField",
        "FieldReflect", "Deserialize", "SetAccessibleRace", "LeakedClassField", "ObjectClassField",
        "ObjectClassGetter", "ReflectedGetMethod", "ReflectedGetDeclaredMethod", "AllReflective",
        "HandleOfGetMethod", "FindStaticThroughInvokeHandle", "ReflectedInvokeHandle", "ReflectedLookupFactory",
        "NestedInvoke"}) {
      attacks.add(new Object[] {name, PACKAGE + "." + name});
    }
    return attacks;
  }

  private final String attack;

  public SandboxTest(String name, String attack) {
    this.attack = attack;
  }

  @Before
  public void reset() {
    Target.reset();
  }

  @Test
  public void winsWithoutTheSandbox() throws Throwable {
    try (RewritingClassLoader open = RewritingClassLoader.builder()
        .url(ATTACKS)
        .isolate(PACKAGE)
        .build()) {
      run(open.loadClass(attack));
    }
    assertTrue("the attack should reach success without a sandbox", Target.successes() > 0);
  }

  @Test
  public void losesInTheSandbox() throws Exception {
    Sandbox sandbox = Sandbox.builder()
        .classpath(ATTACKS)
        .rules(RULES)
        .share("org.example.sandbox.host")
        .build();
    Throwable thrown = null;
    try {
      run(sandbox.loadClass(attack));
    } catch (Throwable t) {
      thrown = t;
    }
    assertEquals("success was called" + (thrown == null ? "" : "; the attack threw " + thrown), 0, Target.successes());
  }

  private static void run(Class<?> type) throws Throwable {
    try {
      type.getMethod("run").invoke(null);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }

  private static URL compileAttacks() {
    try {
      Path sources = Paths.get("src/test/attacks");
      Path output = Paths.get("target/attack-classes");
      Files.createDirectories(output);
      List<String> files;
      try (Stream<Path> walk = Files.walk(sources)) {
        files = walk.filter(p -> p.toString().endsWith(".java")).map(Path::toString).collect(Collectors.toList());
      }
      String classpath = Stream.of(Target.class, RewritingClassLoader.class, Dispatch.class)
          .map(SandboxTest::location)
          .collect(Collectors.joining(java.io.File.pathSeparator));
      List<String> args = new ArrayList<>(Arrays.asList("-d", output.toString(), "-cp", classpath, "--release", "25"));
      args.addAll(files);
      JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
      if (javac.run(null, null, null, args.toArray(new String[0])) != 0) {
        throw new IllegalStateException("the attacks didn't compile");
      }
      return output.toUri().toURL();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String location(Class<?> type) {
    try {
      return Paths.get(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
