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

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

/**
 * Runs {@link ClassRedirector} on every class the JVM loads outside the platform. A record, so
 * its rules can't be swapped even through reflection.
 */
record RedirectTransformer(AgentRules rules, ClassRedirector redirector) implements ClassFileTransformer {
  private static final String OWN_PACKAGE = "com/xiantrimble/chlorine/agent/";

  RedirectTransformer(AgentRules rules) {
    this(rules, new ClassRedirector(rules));
  }

  @Override
  public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining,
      ProtectionDomain domain, byte[] classFile) {
    if (!applies(loader, className)) return null;
    try {
      return redirector.rewrite(loader, classFile);
    } catch (Throwable t) {
      // The JVM ignores what a transformer throws and loads the class as it was, so say so.
      System.err.println("chlorine-agent: could not read " + className + ", so it is loaded as it is: " + t);
      return null;
    }
  }

  /** Platform classes are never rewritten, and neither is the agent itself. */
  static boolean applies(ClassLoader loader, String className) {
    if (loader == null || loader == ClassLoader.getPlatformClassLoader() || className == null) return false;
    return !(className.startsWith(OWN_PACKAGE) && loader == RedirectTransformer.class.getClassLoader());
  }
}
