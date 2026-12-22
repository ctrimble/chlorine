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
/**
 * A class loader that applies a rule set to the code it loads, so that code can't get around
 * the rules.
 *
 * <p>Build one with {@link com.xiantrimble.chlorine.sandbox.Sandbox#builder()}. Sandboxed code
 * that creates class loaders, defines classes from bytes, or uses reflection and method handles
 * still meets the rules: {@link com.xiantrimble.chlorine.sandbox.Seal} stands in for those JDK
 * methods, and class loaders written in the sandbox are changed to extend one of the sealed
 * loaders in this package.
 */
package com.xiantrimble.chlorine.sandbox;
