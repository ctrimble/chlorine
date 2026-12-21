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
import static org.junit.Assert.fail;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.tools.ToolProvider;

import org.example.sandbox.host.Greeter;
import org.junit.Assume;
import org.junit.Test;

import com.xiantrimble.chlorine.rewrite.MethodRef;
import com.xiantrimble.chlorine.rewrite.RewritingClassLoader;
import com.xiantrimble.chlorine.rewrite.RuleSet;

/**
 * Sandboxed code should behave as it would outside the sandbox, apart from what the rules
 * change. Each test here is a case where it once didn't.
 */
public class SandboxBehaviourTest {
  static final String PACKAGE = "org.example.sandbox.behaviour";
  static final String HOST = "org.example.sandbox.host";

  static final Path CLASSES = compile();

  @Test
  public void enumConstantsCantBeCreatedReflectively() throws Throwable {
    try {
      run(sandbox(RuleSet.EMPTY).loadClass(PACKAGE + ".EnumConstant"), "run");
      fail("made a second enum constant");
    } catch (IllegalArgumentException expected) {
      assertEquals("Cannot reflectively create enum objects", expected.getMessage());
    }
  }

  @Test
  public void invokeDefaultFollowsTheRules() throws Throwable {
    RuleSet rules = RuleSet.builder()
        .redirectInstance(MethodRef.of(Greeter.class, "greet", "()Ljava/lang/String;"),
            MethodRef.of(Greeter.class, "replaced", "(Lorg/example/sandbox/host/Greeter;)Ljava/lang/String;"))
        .build();
    Class<?> type = sandbox(rules).loadClass(PACKAGE + ".DefaultMethods");
    assertEquals("replaced", run(type, "direct"));
    assertEquals("replaced", run(type, "invokeDefault"));
  }

  @Test
  public void invokeDefaultChecksAccessAsTheCaller() throws Throwable {
    Class<?> type = sandbox(RuleSet.EMPTY).loadClass(PACKAGE + ".DefaultMethods");
    assertEquals("hello", run(type, "packagePrivate"));
  }

  @Test
  public void findSpecialForSuperLoadClassDoesNotRecurse() throws Throwable {
    assertEquals("java.lang.String", run(sandbox(RuleSet.EMPTY).loadClass(PACKAGE + ".SuperHandleLoader"), "run"));
  }

  @Test
  public void classesDefinedFromBytesSeeTheirOwnHierarchy() throws Throwable {
    assertEquals("true", run(sandbox(RuleSet.EMPTY).loadClass(PACKAGE + ".Definer"), "run"));
  }

  @Test
  public void aHostLoaderThatDelegatesWorks() throws Throwable {
    try (URLClassLoader host = new URLClassLoader("host", new URL[0], getClass().getClassLoader())) {
      Sandbox sandbox = Sandbox.builder().classpath(CLASSES).share(HOST).hostLoader(host).build();
      Class<?> type = sandbox.loadClass(PACKAGE + ".UsesHost");
      assertEquals("java.lang.String", run(type, "loads"));
      assertEquals("replaced", run(type, "shared"));
    }
  }

  @Test
  public void maximallySpecificDefaultMethodsAreRedirected() throws Throwable {
    String mixed = PACKAGE + ".mixed";
    RuleSet rules = RuleSet.builder()
        .redirectInstance(MethodRef.ofInterface(mixed + ".Special", "m", "()Ljava/lang/String;"),
            MethodRef.of(mixed + ".Mixed", "replaced", "(Lorg/example/sandbox/behaviour/mixed/Special;)Ljava/lang/String;"))
        .build();
    try (RewritingClassLoader loader = RewritingClassLoader.builder()
        .url(CLASSES.toUri().toURL()).rules(rules).isolate(mixed).build()) {
      Class<?> type = loader.loadClass(mixed + ".Mixed");
      assertEquals("replaced", run(type, "baseFirst"));
      assertEquals("replaced", run(type, "specialFirst"));
    }
  }

  @Test
  public void packagesComeFromTheJarManifest() throws Throwable {
    Path jar = jar();
    URL url = jar.toUri().toURL();
    try (URLClassLoader sandboxLoader = (URLClassLoader) Sandbox.builder().classpath(url).build().loader()) {
      assertEquals("behaviour 1.2.3", run(sandboxLoader.loadClass(PACKAGE + ".PackageInfo"), "run"));
    }
    try (RewritingClassLoader loader = RewritingClassLoader.builder().url(url)
        .rules(RuleSet.builder().redirectStatic(MethodRef.of("x.Y", "z", "()V"), MethodRef.of("x.Y", "w", "()V")).build())
        .isolate(PACKAGE).build()) {
      assertEquals("behaviour 1.2.3", run(loader.loadClass(PACKAGE + ".PackageInfo"), "run"));
    }
  }

  @Test
  public void closedLoadersLeaveNoJarOpen() throws Throwable {
    Path fds = Paths.get("/proc/self/fd");
    Assume.assumeTrue("needs /proc to count open files", Files.isDirectory(fds));
    Path jar = jar();
    URL url = jar.toUri().toURL();
    try (URLClassLoader sandboxLoader = (URLClassLoader) Sandbox.builder().classpath(url).build().loader()) {
      run(sandboxLoader.loadClass(PACKAGE + ".PackageInfo"), "run");
    }
    assertEquals(0, openFiles(fds, jar));
    try (RewritingClassLoader loader = RewritingClassLoader.builder().url(url).isolate(PACKAGE).build()) {
      run(loader.loadClass(PACKAGE + ".PackageInfo"), "run");
    }
    assertEquals(0, openFiles(fds, jar));
  }

  private static Sandbox sandbox(RuleSet rules) {
    return Sandbox.builder().classpath(CLASSES).rules(rules).share(HOST).build();
  }

  private static Object run(Class<?> type, String method) throws Throwable {
    try {
      return type.getMethod(method).invoke(null);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }

  private static long openFiles(Path fds, Path file) throws IOException {
    Path real = file.toRealPath();
    try (Stream<Path> list = Files.list(fds)) {
      return list.filter(fd -> {
        try {
          return Files.readSymbolicLink(fd).equals(real);
        } catch (IOException | UnsupportedOperationException e) {
          return false;
        }
      }).count();
    }
  }

  /** A fresh jar of the behaviour classes whose manifest names their package. */
  private static Path jar() throws IOException {
    Manifest manifest = new Manifest();
    Attributes main = manifest.getMainAttributes();
    main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
    main.put(Attributes.Name.IMPLEMENTATION_TITLE, "behaviour");
    main.put(Attributes.Name.IMPLEMENTATION_VERSION, "1.2.3");
    Path jar = Files.createTempFile(Paths.get("target"), "behaviour", ".jar");
    String entry = PACKAGE.replace('.', '/') + "/PackageInfo.class";
    try (OutputStream file = Files.newOutputStream(jar); JarOutputStream out = new JarOutputStream(file, manifest)) {
      out.putNextEntry(new JarEntry(entry));
      out.write(Files.readAllBytes(CLASSES.resolve(entry)));
      out.closeEntry();
    }
    return jar;
  }

  /**
   * Compiles the sandboxed sources into their own directory, so the host never has a copy, and
   * adds the class file of {@code Generated} there as a plain resource for {@code Definer}.
   */
  private static Path compile() {
    try {
      Path output = Paths.get("target/behaviour-classes");
      Path generated = Paths.get("target/behaviour-generated");
      String classpath = location(Greeter.class);
      javac(Paths.get("src/test/behaviour"), output, classpath);
      javac(Paths.get("src/test/generated"), generated, classpath);
      String name = PACKAGE.replace('.', '/') + "/Generated";
      Files.copy(generated.resolve(name + ".class"), output.resolve(PACKAGE.replace('.', '/') + "/Generated.bytes"),
          java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      return output;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void javac(Path sources, Path output, String classpath) throws IOException {
    Files.createDirectories(output);
    List<String> args = new ArrayList<>(Arrays.asList("-d", output.toString(), "-cp", classpath, "--release", "25"));
    try (Stream<Path> walk = Files.walk(sources)) {
      args.addAll(walk.filter(p -> p.toString().endsWith(".java")).map(Path::toString).collect(Collectors.toList()));
    }
    if (ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(new String[0])) != 0) {
      throw new IllegalStateException("couldn't compile " + sources);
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
