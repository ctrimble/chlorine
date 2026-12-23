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
package com.xiantrimble.chlorine.agent;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.tools.ToolProvider;

import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Runs the class loader version's attacks in a JVM started with the agent. Every attack that
 * tries to run {@code Target.success()} reaches it without the agent and never does with it.
 * The attacks that change Target's counters directly win either way: the agent decides what
 * code runs, not who can touch which field.
 */
public class AgentAttackTest {
  /** Attacks that try to run success() some way. */
  static final List<String> CALLS = List.of(
      "DirectCall", "ReflectiveCall", "ReflectionOfReflection", "HandleCall", "HandleOfLookup",
      "ReflectedLookup", "UnreflectCall", "MethodReference", "ConstantDescCall",
      "NewURLClassLoader", "ReflectedURLClassLoader", "ChildFirstURLLoader", "DefiningLoader",
      "ReflectiveDefine", "LookupDefineClass", "HiddenClass", "SystemLoader", "ContextLoader",
      "ForNameSystemLoader", "DirectChlorine", "MetaInvoke", "HandleToMethodInvoke", "InvokeDefaultProxy",
      "ClassValueAttack", "MethodHandleProxiesAttack", "LambdaMetafactoryDirect", "Deserialize",
      "LeakedClassField", "ObjectClassField", "ObjectClassGetter", "ReflectedGetMethod", "ReflectedGetDeclaredMethod",
      "AllReflective", "HandleOfGetMethod", "FindStaticThroughInvokeHandle", "ReflectedInvokeHandle",
      "ReflectedLookupFactory", "NestedInvoke");

  /** Attacks that change the counters instead of running success(). */
  static final List<String> STATE = List.of("FakeWin", "FieldReflect", "PrivateLookupField", "SetAccessibleRace");

  /** Ways to call URL.getHost, String.toUpperCase and Thread.getName, whose classes the agent can't change. */
  static final List<String> JDK_CALLS = List.of("Direct", "MethodReference", "Reflection", "ReflectionOfReflection",
      "ReflectionOfReflectionTwice", "NestedChains", "ReflectedGetMethod", "AllReflective", "HandleOfGetMethod",
      "FindVirtualThroughInvokeHandle", "ReflectedInvokeHandle", "FindVirtual", "Unreflect", "Bind", "HandleOfFindVirtual", "ReflectedLookup", "HandleProxy", "MethodHandleDesc",
      "ConstantDesc", "DynamicConstant", "DynamicConstantSubclass", "DynamicConstantSuperCall", "HiddenClass",
      "NoParentLoader", "UpperDirect", "UpperReflection", "UpperNoParentLoader", "InheritedDirect",
      "InheritedMethodReference", "InheritedFindVirtual", "InheritedReflection");

  /** Ways to open the agent's own classes. */
  static final List<String> AGENT_INTERNALS = List.of("GateField", "GateFieldTry", "GateFieldReflected",
      "GateFieldHandle", "GateFieldArray", "GatePrivateLookup");

  static Path programs;
  static Path agentJar;

  @BeforeClass
  public static void build() throws IOException {
    programs = compile();
    agentJar = agentJar();
  }

  @Test
  public void everyCallRouteReachesSuccessWithoutTheAgent() throws Exception {
    Map<String, String> results = run(false, CALLS);
    for (String attack : CALLS) {
      assertTrue(attack + ": " + results.get(attack), results.get(attack).contains("successes=") && !results.get(attack).contains("successes=0"));
    }
  }

  @Test
  public void noCallRouteReachesSuccessWithTheAgent() throws Exception {
    Map<String, String> results = run(true, CALLS);
    for (String attack : CALLS) {
      assertTrue(attack + ": " + results.get(attack), results.get(attack).contains("successes=0"));
    }
  }

  @Test
  public void everyNestedChainEndsAtFailureWithTheAgent() throws Exception {
    String without = run(false, List.of("NestedInvoke")).get("NestedInvoke");
    String with = run(true, List.of("NestedInvoke")).get("NestedInvoke");
    Matcher chains = Pattern.compile("successes=(\\d+) failures=0").matcher(without);
    assertTrue(without, chains.matches() && Integer.parseInt(chains.group(1)) >= 100);
    assertEquals("successes=0 failures=" + chains.group(1), with);
  }

  @Test
  public void theAgentDoesNotGuardFields() throws Exception {
    Map<String, String> results = run(true, STATE);
    for (String attack : STATE) {
      assertTrue(attack + ": " + results.get(attack), !results.get(attack).contains("successes=0"));
    }
  }

  @Test
  public void anAgentAttachedLaterRewritesClassesAlreadyLoaded() throws Exception {
    Map<String, String> results = java(List.of("-Djdk.attach.allowAttachSelf=true", "-XX:+EnableDynamicAgentLoading"),
        "org.example.agent.LateAttach", List.of(agentJar.toAbsolutePath().toString()), 1);
    assertEquals("successes=1 failures=1", results.get("LateAttach"));
  }

  @Test
  public void everyJdkRouteReachesTheRealMethodWithoutTheAgent() throws Exception {
    Map<String, String> results = runJdk(false, JDK_CALLS);
    for (String attack : JDK_CALLS) {
      String result = results.get(attack);
      assertTrue(attack + ": " + result, Set.of("real.example", "ABC", "real-thread").contains(result));
    }
  }

  @Test
  public void everyJdkRouteReachesTheReplacementWithTheAgent() throws Exception {
    Map<String, String> results = runJdk(true, JDK_CALLS);
    for (String attack : JDK_CALLS) {
      String result = results.get(attack);
      assertTrue(attack + ": " + result, Set.of("rewritten.example", "REWRITTEN", "rewritten-thread").contains(result));
    }
  }

  @Test
  public void theAgentsOwnClassesStayClosed() throws Exception {
    Map<String, String> without = runJdk(false, AGENT_INTERNALS);
    Map<String, String> with = runJdk(true, AGENT_INTERNALS);
    for (String attack : AGENT_INTERNALS) {
      assertEquals(attack, "open", without.get(attack));
      assertEquals(attack, "closed", with.get(attack));
    }
  }

  private static Map<String, String> runJdk(boolean withAgent, List<String> attacks) throws Exception {
    List<String> options = withAgent ? List.of("-javaagent:" + agentJar + "=org.example.agent.jdk.JdkRules") : List.of();
    List<String> args = new ArrayList<>();
    args.add(programs.toAbsolutePath().toString());
    args.addAll(attacks);
    return java(options, "org.example.agent.jdk.JdkAttackRunner", args, attacks.size());
  }

  private static Map<String, String> run(boolean withAgent, List<String> attacks) throws Exception {
    List<String> options = withAgent ? List.of("-javaagent:" + agentJar + "=org.example.agent.TestRules") : List.of();
    return java(options, "org.example.agent.AttackRunner", attacks, attacks.size());
  }

  private static Map<String, String> java(List<String> options, String main, List<String> args, int expected)
      throws Exception {
    List<String> command = new ArrayList<>();
    command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
    command.addAll(options);
    command.add("-cp");
    command.add(programs + File.pathSeparator + System.getProperty("java.class.path"));
    command.add(main);
    command.addAll(args);
    ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
    builder.environment().remove("JAVA_TOOL_OPTIONS");
    Process process = builder.start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertTrue("the attack JVM didn't finish", process.waitFor(2, TimeUnit.MINUTES));
    assertEquals(output, 0, process.exitValue());
    Map<String, String> results = new LinkedHashMap<>();
    Matcher lines = Pattern.compile("^RESULT (\\S+) (.*)$", Pattern.MULTILINE).matcher(output);
    while (lines.find()) results.put(lines.group(1), lines.group(2));
    assertEquals(output, expected, results.size());
    return results;
  }

  /** The attacks, Target and the runner, compiled where only the attack JVM sees them. */
  private static Path compile() throws IOException {
    Path output = Paths.get("target/agent-programs");
    Files.createDirectories(output);
    List<String> args = new ArrayList<>(Arrays.asList("-d", output.toString(), "-cp",
        System.getProperty("java.class.path"), "--release", "25"));
    for (Path root : List.of(Paths.get("../asm/src/test/attacks"), Paths.get("src/test/programs"))) {
      try (Stream<Path> walk = Files.walk(root)) {
        // SharedHelper needs the sharing tests' host classes and isn't an attack on call routes.
        args.addAll(walk.filter(p -> p.toString().endsWith(".java") && !p.endsWith("SharedHelper.java")).map(Path::toString).collect(Collectors.toList()));
      }
    }
    args.add("../asm/src/test/java/org/example/sandbox/host/Target.java");
    args.add("../asm/src/test/java/org/example/sandbox/host/Plugins.java");
    args.add("../asm/src/test/java/org/example/sandbox/hidden/Backdoor.java");
    if (ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(new String[0])) != 0) {
      throw new IllegalStateException("the attack programs didn't compile");
    }
    return output;
  }

  /** The agent's classes in a jar with the agent manifest, as the build would package them. */
  private static Path agentJar() throws IOException {
    Path classes = Paths.get("target/classes");
    Manifest manifest = new Manifest();
    Attributes main = manifest.getMainAttributes();
    main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
    main.putValue("Premain-Class", ChlorineAgent.class.getName());
    main.putValue("Agent-Class", ChlorineAgent.class.getName());
    main.putValue("Can-Retransform-Classes", "true");
    Path jar = Paths.get("target/test-chlorine-agent.jar");
    try (OutputStream file = Files.newOutputStream(jar); JarOutputStream out = new JarOutputStream(file, manifest);
        Stream<Path> walk = Files.walk(classes)) {
      for (Path path : walk.filter(Files::isRegularFile).collect(Collectors.toList())) {
        out.putNextEntry(new JarEntry(classes.relativize(path).toString().replace(File.separatorChar, '/')));
        out.write(Files.readAllBytes(path));
        out.closeEntry();
      }
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    return jar;
  }
}
