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
 * Rules for rewriting method calls, and the class loader that applies them.
 *
 * <p>A {@link com.xiantrimble.chlorine.rewrite.RuleSet} says which calls to change: each rule
 * names a method or constructor with a {@link com.xiantrimble.chlorine.rewrite.MethodRef} and
 * redirects calls to it to a static method, or denies them.
 * {@link com.xiantrimble.chlorine.rewrite.ClassRewriter} applies a rule set to one class file,
 * and {@link com.xiantrimble.chlorine.rewrite.RewritingClassLoader} applies it to every class it
 * defines.
 */
package com.xiantrimble.chlorine.rewrite;
