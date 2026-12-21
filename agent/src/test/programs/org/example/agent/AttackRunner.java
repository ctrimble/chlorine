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
package org.example.agent;

import java.lang.reflect.InvocationTargetException;

import org.example.sandbox.host.Target;

/** Runs each attack named on the command line and prints how many times success and failure ran. */
public class AttackRunner {
  public static void main(String[] args) throws Exception {
    for (String name : args) {
      Target.reset();
      String thrown = "";
      try {
        Class.forName("org.example.sandbox.attacks." + name).getMethod("run").invoke(null);
      } catch (InvocationTargetException e) {
        thrown = " threw=" + e.getCause();
      } catch (Throwable t) {
        thrown = " threw=" + t;
      }
      System.out.println("RESULT " + name + " successes=" + Target.successes() + " failures=" + Target.failures()
          + thrown.replace('\n', ' '));
    }
  }
}
