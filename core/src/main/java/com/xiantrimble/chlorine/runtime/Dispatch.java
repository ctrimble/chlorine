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
package com.xiantrimble.chlorine.runtime;

import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Bootstrap for calls the rewriter couldn't resolve ahead of time, because part of the
 * callee's class hierarchy wasn't available when the caller was rewritten. The call is
 * resolved the way the JVM would resolve it; when it lands on the redirected method, the
 * call site is bound to the replacement instead.
 */
public final class Dispatch {
  private static final int INVOKEVIRTUAL = 182;
  private static final int INVOKESPECIAL = 183;
  private static final int INVOKESTATIC = 184;
  private static final int INVOKEINTERFACE = 185;

  /** The replacement is called with the same arguments. */
  public static final int PLAIN = 0;
  /** The replacement also takes the caller's lookup as its last argument. */
  public static final int CALLER_LOOKUP = 1;
  /** The call is denied; the replacement is ignored. */
  public static final int DENY = 2;

  private Dispatch() {}

  /**
   * @param opcode the original invoke instruction.
   * @param owner the class named in the original call.
   * @param redirectedOwner the binary name of the class that declares the redirected method.
   * @param mode {@link #PLAIN}, {@link #CALLER_LOOKUP} or {@link #DENY}.
   * @param replacement the static method that replaces it.
   */
  public static CallSite bootstrap(MethodHandles.Lookup caller, String name, MethodType type, int opcode,
      Class<?> owner, String redirectedOwner, int mode, MethodHandle replacement) throws ReflectiveOperationException {
    MethodHandle original;
    switch (opcode) {
      case INVOKESTATIC:
        original = caller.findStatic(owner, name, type);
        break;
      case INVOKEVIRTUAL:
      case INVOKEINTERFACE:
        original = caller.findVirtual(owner, name, type.dropParameterTypes(0, 1));
        break;
      case INVOKESPECIAL:
        original = caller.findSpecial(owner, name, type.dropParameterTypes(0, 1), caller.lookupClass());
        break;
      default:
        throw new IllegalArgumentException("Unexpected opcode " + opcode);
    }
    Class<?> declaring = caller.revealDirect(original).getDeclaringClass();
    if (!isRedirected(caller, declaring, redirectedOwner)) {
      return new ConstantCallSite(original.asType(type));
    }
    MethodHandle target;
    switch (mode) {
      case CALLER_LOOKUP:
        target = MethodHandles.insertArguments(replacement, replacement.type().parameterCount() - 1, caller);
        break;
      case DENY:
        MethodHandle thrower = MethodHandles.throwException(type.returnType(), SecurityException.class);
        thrower = MethodHandles.insertArguments(thrower, 0, Denied.denied(redirectedOwner + "." + name));
        target = MethodHandles.dropArguments(thrower, 0, type.parameterList());
        break;
      default:
        target = replacement;
    }
    return new ConstantCallSite(target.asType(type));
  }

  /**
   * Matches by name. A class from another loader with the same name is also redirected, which
   * can only make the rule apply more often, never less.
   */
  private static boolean isRedirected(MethodHandles.Lookup caller, Class<?> declaring, String redirectedOwner) {
    return declaring.getName().equals(redirectedOwner);
  }
}
