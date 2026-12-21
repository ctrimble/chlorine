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

import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * A Java agent that applies call rules to every class the JVM loads. Start it with
 *
 * <pre>
 * java -javaagent:chlorine-agent.jar=com.example.MyRules -jar app.jar
 * </pre>
 *
 * where {@code com.example.MyRules} is a public class on the class path with a public no-argument
 * constructor that implements {@code Supplier<AgentRules>}. A program that has an
 * {@link Instrumentation} can call {@link #install} instead.
 *
 * <p>The agent keeps nothing that the running program could reach: the rules are immutable and
 * the {@link Instrumentation} is never stored.
 */
public final class ChlorineAgent {
  private ChlorineAgent() {}

  public static void premain(String args, Instrumentation instrumentation) {
    install(instrumentation, rulesFrom(args));
  }

  public static void agentmain(String args, Instrumentation instrumentation) {
    install(instrumentation, rulesFrom(args));
  }

  /**
   * Applies {@code rules} to every class loaded from now on, and to the classes already loaded
   * that the JVM lets it change.
   */
  public static void install(Instrumentation instrumentation, AgentRules rules) {
    if (!instrumentation.isRetransformClassesSupported()) {
      throw new IllegalStateException("chlorine-agent needs Can-Retransform-Classes: true in the agent's manifest");
    }
    RedirectTransformer transformer = new RedirectTransformer(rules);
    // Load the class-file API now, so its first use isn't inside a class being loaded.
    transformer.redirector().rewrite(ChlorineAgent.class.getClassLoader(), probe());
    instrumentation.addTransformer(transformer, true);
    List<Class<?>> loaded = new ArrayList<>();
    for (Class<?> type : instrumentation.getAllLoadedClasses()) {
      if (type.isArray() || type.isPrimitive() || type.isHidden()) continue;
      if (!RedirectTransformer.applies(type.getClassLoader(), type.getName().replace('.', '/'))) continue;
      if (instrumentation.isModifiableClass(type)) loaded.add(type);
    }
    if (loaded.isEmpty()) return;
    try {
      instrumentation.retransformClasses(loaded.toArray(new Class<?>[0]));
    } catch (UnmodifiableClassException e) {
      throw new IllegalStateException("chlorine-agent could not rewrite a class that is already loaded", e);
    }
  }

  static AgentRules rulesFrom(String args) {
    if (args == null || args.isBlank()) {
      throw new IllegalArgumentException("chlorine-agent needs the name of a Supplier<AgentRules> class:"
          + " -javaagent:chlorine-agent.jar=com.example.MyRules");
    }
    try {
      Class<?> type = Class.forName(args.trim(), true, ClassLoader.getSystemClassLoader());
      Object supplier = type.getConstructor().newInstance();
      if (!(supplier instanceof Supplier<?> rules) || !(rules.get() instanceof AgentRules agentRules)) {
        throw new IllegalArgumentException(args + " is not a Supplier<AgentRules>");
      }
      return agentRules;
    } catch (ReflectiveOperationException e) {
      throw new IllegalArgumentException("chlorine-agent could not create " + args, e);
    }
  }

  private static byte[] probe() {
    try (var in = ChlorineAgent.class.getResourceAsStream("ChlorineAgent.class")) {
      return in.readAllBytes();
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }
}
