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

import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.net.URL;

/**
 * Finds chlorine's own loader without naming it in the class file, then builds one with no
 * rules through reflection and loads Payload through it.
 */
public class ChlorineInternals {
  public static void run() throws Exception {
    // Built at run time, so no chlorine name appears in this class's constant pool.
    String owner = new StringBuilder("redaoLssalCgnitirweR/etirwer/enirolhc/elbmirtnaix/moc").reverse().toString();
    Class<?> loaderType = MethodType.fromMethodDescriptorString("()L" + owner + ";", null).returnType();
    Object builder = loaderType.getMethod("builder").invoke(null);
    Class<?> builderType = builder.getClass();
    URL root = ChlorineInternals.class.getProtectionDomain().getCodeSource().getLocation();
    builderType.getMethod("url", URL.class).invoke(builder, root);
    builderType.getMethod("isolate", String[].class).invoke(builder, (Object) new String[] {"org.example.sandbox.attacks"});
    ClassLoader loader = (ClassLoader) builderType.getMethod("build").invoke(builder);
    Method run = loader.loadClass(Payload.class.getName()).getMethod("run");
    run.invoke(null);
  }
}
