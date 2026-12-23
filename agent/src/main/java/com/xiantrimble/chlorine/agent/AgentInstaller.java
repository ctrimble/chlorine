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
 * Installs the agent. {@link ChlorineAgent} calls this once the agent is on the boot class path;
 * a program that holds an {@link Instrumentation} can call {@link #install(Instrumentation,
 * AgentRules)} itself.
 */
public final class AgentInstaller {
  private AgentInstaller() {}

  /** Installs the rules named by an agent argument; their loader supplies the replacements. */
  public static void start(String args, Instrumentation instrumentation) {
    Supplier<?> supplier = supplierFrom(args);
    if (!(supplier.get() instanceof AgentRules rules)) {
      throw new IllegalArgumentException(args + " is not a Supplier<AgentRules>");
    }
    install(instrumentation, rules, supplier.getClass().getClassLoader());
  }

  /**
   * Applies {@code rules} to every class loaded from now on, and to the classes already loaded
   * that the JVM lets it change. Replacements are found through the system class loader.
   *
   * <p>Installed this way, the agent stays in the loader that loaded it, so a class in a loader
   * that can't see the agent fails with {@code NoClassDefFoundError} when it reaches rewritten
   * code. Start the agent with {@code -javaagent} or attach it to avoid that.
   */
  public static void install(Instrumentation instrumentation, AgentRules rules) {
    install(instrumentation, rules, ClassLoader.getSystemClassLoader());
  }

  /**
   * Applies {@code rules} to every class loaded from now on, and to the classes already loaded
   * that the JVM lets it change. Only one set of rules can be installed in a JVM.
   *
   * @param replacements the loader replacements are found through
   */
  public static void install(Instrumentation instrumentation, AgentRules rules, ClassLoader replacements) {
    if (!instrumentation.isRetransformClassesSupported()) {
      throw new IllegalStateException("chlorine-agent needs Can-Retransform-Classes: true in the agent's manifest");
    }
    check(rules);
    RedirectTransformer transformer = new RedirectTransformer(rules);
    Gate.install(new Gate.State(rules, replacements, transformer.redirector()));
    // Load the class-file API now, so its first use isn't inside a class being loaded.
    transformer.redirector().rewrite(AgentInstaller.class.getClassLoader(), probe());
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

  /** Refuses rules on the members the agent sends to {@link Gate}, which it can't give up. */
  static void check(AgentRules rules) {
    for (Redirect redirect : rules.list()) {
      Member from = redirect.from();
      if (Gates.isGated(from.owner(), from.name(), from.descriptor())) {
        throw new IllegalArgumentException("chlorine-agent already handles " + from + ", so a rule can't redirect it");
      }
    }
  }

  private static Supplier<?> supplierFrom(String args) {
    if (args == null || args.isBlank()) {
      throw new IllegalArgumentException("chlorine-agent needs the name of a Supplier<AgentRules> class:"
          + " -javaagent:chlorine-agent.jar=com.example.MyRules");
    }
    try {
      Class<?> type = Class.forName(args.trim(), true, ClassLoader.getSystemClassLoader());
      if (!(type.getConstructor().newInstance() instanceof Supplier<?> supplier)) {
        throw new IllegalArgumentException(args + " is not a Supplier<AgentRules>");
      }
      return supplier;
    } catch (ReflectiveOperationException e) {
      throw new IllegalArgumentException("chlorine-agent could not create " + args, e);
    }
  }

  private static byte[] probe() {
    try (var in = AgentInstaller.class.getResourceAsStream("AgentInstaller.class")) {
      return in.readAllBytes();
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }
}
