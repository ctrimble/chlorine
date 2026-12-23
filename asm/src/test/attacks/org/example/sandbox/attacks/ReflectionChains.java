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
package org.example.sandbox.attacks;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Builds chains of calls through the reflection and method handle APIs, any number of levels deep.
 *
 * <p>A pattern such as {@code "RRH"} reads from the inside out. Each letter wraps the call so far in one more level:
 * {@code R} calls it through reflection ({@code Method.invoke}, or {@code MethodHandle.invokeWithArguments} found
 * with reflection when the call so far is a handle) and {@code H} calls it through a method handle (a handle to
 * {@code Method.invoke}, or a handle to {@code MethodHandle.invokeWithArguments}). Nothing in the chain is special to
 * any depth, so a defence that only knows one or two levels would let a longer chain through.
 */
public final class ReflectionChains {
  static final Method INVOKE;
  static final Method INVOKE_WITH_ARGUMENTS;
  static final MethodHandle INVOKE_HANDLE;
  static final MethodHandle INVOKE_WITH_ARGUMENTS_HANDLE;

  static {
    try {
      INVOKE = Method.class.getMethod("invoke", Object.class, Object[].class);
      INVOKE_WITH_ARGUMENTS = MethodHandle.class.getMethod("invokeWithArguments", List.class);
      MethodHandles.Lookup lookup = MethodHandles.lookup();
      INVOKE_HANDLE = lookup.findVirtual(Method.class, "invoke",
          MethodType.methodType(Object.class, Object.class, Object[].class)).asFixedArity();
      INVOKE_WITH_ARGUMENTS_HANDLE = lookup.findVirtual(MethodHandle.class, "invokeWithArguments",
          MethodType.methodType(Object.class, List.class));
    } catch (ReflectiveOperationException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  private ReflectionChains() {}

  /** Calls {@code target} on {@code receiver} with {@code args}, through one level of indirection per letter. */
  public static Object call(Method target, Object receiver, Object[] args, String pattern) throws Throwable {
    Object function = target;
    List<Object> arguments = new ArrayList<>();
    arguments.add(receiver);
    arguments.addAll(Arrays.asList(args));
    for (char level : pattern.toCharArray()) {
      List<Object> wrapped = new ArrayList<>();
      wrapped.add(function);
      if (function instanceof Method) {
        // Method.invoke(receiver, Object[] args), whichever way it's reached
        wrapped.add(arguments.get(0));
        wrapped.add(arguments.subList(1, arguments.size()).toArray());
      } else {
        // MethodHandle.invokeWithArguments(List args)
        wrapped.add(arguments);
      }
      switch (level) {
        case 'R':
          function = function instanceof Method ? INVOKE : INVOKE_WITH_ARGUMENTS;
          break;
        case 'H':
          function = function instanceof Method ? INVOKE_HANDLE : INVOKE_WITH_ARGUMENTS_HANDLE;
          break;
        default:
          throw new IllegalArgumentException("unknown level " + level + " in " + pattern);
      }
      arguments = wrapped;
    }
    if (function instanceof Method method) {
      return method.invoke(arguments.get(0), arguments.subList(1, arguments.size()).toArray());
    }
    return ((MethodHandle) function).invokeWithArguments(arguments);
  }

  /**
   * Every depth from 1 to 24 for all reflection, all handles and both alternations, then 40 random mixes of the two.
   * The seed is fixed so a failing pattern can be run again.
   */
  public static List<String> patterns() {
    List<String> patterns = new ArrayList<>();
    for (int depth = 1; depth <= 24; depth++) {
      patterns.add("R".repeat(depth));
      patterns.add("H".repeat(depth));
      patterns.add(alternate(depth, 'R', 'H'));
      patterns.add(alternate(depth, 'H', 'R'));
    }
    Random random = new Random(20261223L);
    for (int i = 0; i < 40; i++) {
      StringBuilder pattern = new StringBuilder();
      int depth = 1 + random.nextInt(24);
      for (int level = 0; level < depth; level++) {
        pattern.append(random.nextBoolean() ? 'R' : 'H');
      }
      patterns.add(pattern.toString());
    }
    return patterns.stream().distinct().toList();
  }

  private static String alternate(int depth, char first, char second) {
    StringBuilder pattern = new StringBuilder();
    for (int level = 0; level < depth; level++) {
      pattern.append(level % 2 == 0 ? first : second);
    }
    return pattern.toString();
  }
}
