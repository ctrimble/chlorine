Chlorine
========

Chlorine is a Java class loader that rewrites code as it loads it. You write
find-and-replace rules for method calls, and every class loaded through Chlorine
gets those rules applied before it runs. In a Chlorine sandbox, loaded code can't
get around the rules by creating its own class loaders, defining classes from
bytes or using reflection and method handles.

Chlorine needs Java 17 or later and uses [ASM](https://asm.ow2.io) 9.

Modules
-------

| Module | Artifact | What it holds |
| --- | --- | --- |
| `core` | `com.xiantrimble.chlorine:chlorine-core` | The small runtime that rewritten code calls. |
| `asm` | `com.xiantrimble.chlorine:chlorine-asm` | Rules, the rewriting class loader and the sandbox. |
| `demo` | `com.xiantrimble.chlorine:chlorine-demo` | The success-or-failure challenge. |

Nothing is published yet. Build it with `mvn install` and depend on
`chlorine-asm` at `0.0.1-SNAPSHOT`.

Rules
-----

A `RuleSet` says which calls to change. Each rule names a method by its owner,
name and JVM descriptor:

```java
import com.xiantrimble.chlorine.rewrite.MethodRef;
import com.xiantrimble.chlorine.rewrite.RuleSet;

RuleSet rules = RuleSet.builder()
    // System.currentTimeMillis() becomes FixedClock.millis()
    .redirectStatic(
        MethodRef.of(System.class, "currentTimeMillis", "()J"),
        MethodRef.of(FixedClock.class, "millis", "()J"))
    // Calling System.exit(int) throws a SecurityException instead
    .denyStatic(MethodRef.of(System.class, "exit", "(I)V"))
    .build();
```

The builder can also:

- redirect instance methods and constructors to static methods
  (`redirectInstance`, `redirectConstructor`);
- change a class's superclass (`rebase`);
- reject any class that refers to a package (`forbid`);
- combine rule sets (`include`);
- add a raw ASM `ClassVisitor` for changes the rules can't express (`classVisitor`).

Rewriting class loader
----------------------

`RewritingClassLoader` is a `URLClassLoader` that applies a rule set to each
class it defines. It delegates to its parent first, so classes the parent can
load are not rewritten, except in packages you isolate:

```java
ClassLoader loader = RewritingClassLoader.builder()
    .urls(appJar)
    .rules(rules)
    .isolate("com.example.app")
    .build();
```

This is the light option. Code it loads can still create a loader of its own or
use reflection to reach code the rules never saw.

Sandbox
-------

`Sandbox` is the option that can't be escaped. It applies your rules plus its
own to every class it loads:

```java
import com.xiantrimble.chlorine.sandbox.Sandbox;

Sandbox sandbox = Sandbox.builder()
    .classpath(Path.of("untrusted.jar"))
    .rules(rules)
    .share("com.example.api")
    .build();

Class<?> main = sandbox.loadClass("com.example.untrusted.Main");
```

What the sandbox does:

- **Class loaders:** a loader written inside the sandbox is changed to extend one
  of Chlorine's sealed loaders, and any parent it names is replaced with the
  sandbox's loader. Every class it defines is rewritten first.
- **Defining classes:** every `defineClass` call, `Lookup.defineClass` and
  hidden class goes through the rules first.
- **Reflection and method handles:** a reflective call or method handle for a
  redirected method lands on the replacement, and a denied one throws.
- **Visibility:** sandboxed code sees only the packages `java.base` exports, the
  packages you share and the Chlorine classes rewritten code calls. Reflection
  on any other class is denied.
- **Other ways to run code:** native libraries, starting processes, module
  layers, `ServiceLoader` and `ToolProvider` are denied, because each would run
  code the rules never see.

### Sharing packages

`share` lets sandboxed code call the host's classes in a package and its
subpackages. Shared classes are loaded by the host and are not rewritten, so a
shared class that loads classes for sandboxed code would let it out. By default
`build()` refuses a shared package that holds a class loader, creates one or
defines classes. That check reads class files, so it can't see shared code that
reaches a loader through reflection. To share code you trust anyway:

```java
Sandbox.builder()
    .share("com.example.plugins")
    .strictSharing(false)
    ...
```

### What the sandbox doesn't cover

- **Fields:** Chlorine rewrites method calls and mediates class loading, not
  field reads and writes. Rules redirect methods, so reading or writing a field
  isn't redirected, and a shared or `java.base` class that exposes a public,
  mutable field (or a non-final `static`) can have it read and set from the
  sandbox. `setAccessible` and `privateLookupIn` stay sealed, so a class's
  private fields are still its own.
- **Shared code** is the host's own code and runs without the rules.
- **The host classpath:** classes that are also on the host's classpath can be
  reached there, so keep the sandbox's classpath off it.
- **The JVM itself:** Java agents, JVM flags, attaching to the running JVM and
  native code that is already loaded are outside Chlorine. Run the JVM with
  `-XX:+DisableAttachMechanism` when that matters.

The challenge
-------------

The `demo` module is a challenge: make `Challenge.success()` run inside a
sandbox that rewrites it to `Challenge.failure()`. With
[JBang](https://www.jbang.dev):

```
jbang challenge@ctrimble/chlorine Attack.java
```

[demo/README.md](demo/README.md) has the rules and five example attacks.

Building
--------

```
mvn install
```

License
-------

Apache License, Version 2.0. See [LICENSE](LICENSE).
