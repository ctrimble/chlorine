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
package org.example.sandbox.behaviour;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** A loader whose loadClass calls super.loadClass through a findSpecial handle. */
public class SuperHandleLoader extends ClassLoader {
  private static final MethodHandle SUPER_LOAD;

  static {
    try {
      SUPER_LOAD = MethodHandles.lookup().findSpecial(ClassLoader.class, "loadClass",
          MethodType.methodType(Class.class, String.class, boolean.class), SuperHandleLoader.class);
    } catch (ReflectiveOperationException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  public SuperHandleLoader(ClassLoader parent) {
    super(parent);
  }

  @Override
  protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
    try {
      return (Class<?>) SUPER_LOAD.invokeExact(this, name, resolve);
    } catch (ClassNotFoundException | RuntimeException | Error e) {
      throw e;
    } catch (Throwable t) {
      throw new IllegalStateException(t);
    }
  }

  public static String run() throws Exception {
    return new SuperHandleLoader(SuperHandleLoader.class.getClassLoader()).loadClass("java.lang.String").getName();
  }
}
