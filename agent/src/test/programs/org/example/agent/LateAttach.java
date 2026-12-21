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

import com.sun.tools.attach.VirtualMachine;

import org.example.sandbox.host.Target;

/** Calls success, attaches the agent to its own JVM, then calls success again. */
public class LateAttach {
  public static void main(String[] args) throws Exception {
    Target.success();
    VirtualMachine vm = VirtualMachine.attach(String.valueOf(ProcessHandle.current().pid()));
    try {
      vm.loadAgent(args[0], TestRules.class.getName());
    } finally {
      vm.detach();
    }
    Target.success();
    System.out.println("RESULT LateAttach successes=" + Target.successes() + " failures=" + Target.failures());
  }
}
