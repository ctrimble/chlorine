---
title: Sandbox
description: The Sandbox class loader applies your rules to the code it loads, and keeps that code from getting around them through class loaders, defineClass, hidden classes, reflection or method handles.
---

`Sandbox`, from `com.xiantrimble.chlorine.sandbox`, is the class loader to use when the code you
load shouldn’t be able to get around the rules. It applies your [rules](/chlorine/guides/rules/)
plus its own to every class it loads.

```java
import com.xiantrimble.chlorine.sandbox.Sandbox;

Sandbox sandbox = Sandbox.builder()
    .classpath(Path.of("untrusted.jar"))
    .rules(rules)
    .share("com.example.api")
    .build();

Class<?> main = sandbox.loadClass("com.example.untrusted.Main");
```

The builder takes:

- `classpath(...)`: the jars and directories to load from, as `Path`s or `URL`s;
- `rules(...)`: your rule set;
- `share(...)`: packages of the host’s that sandboxed code may use (see
  [Sharing with the sandbox](/chlorine/guides/sharing/));
- `strictSharing(boolean)` and `hostLoader(...)`: how sharing works;
- `hide(...)`: `java.base` packages to hide from sandboxed code, on top of `java.lang.foreign`,
  which is always hidden;
- `name(...)`: the loader’s name.

`sandbox.loader()` is the class loader itself, and `sandbox.contains(type)` tells you whether a
class was loaded or defined by this sandbox.

## Keep the code off your own class path

A sandbox only protects code that exists nowhere but inside it. If the classes you sandbox are also
on the host’s class path, sandboxed code can reach the host’s unrewritten copies there. Load them
from a jar or directory that only the sandbox reads.

## What the sandbox does

- **Class loaders:** a loader written inside the sandbox is changed to extend one of Chlorine’s
  sealed loaders, and any parent it names is replaced with the sandbox’s loader. Every class it
  defines is rewritten first.
- **Defining classes:** every `defineClass` call, `Lookup.defineClass` and hidden class goes
  through the rules first.
- **Reflection and method handles:** a reflective call or method handle for a redirected method
  lands on the replacement, and a denied one throws. `setAccessible` and `privateLookupIn` work
  only on the sandbox’s own classes.
- **Visibility:** sandboxed code sees only the packages `java.base` exports, the packages you
  share and the Chlorine classes rewritten code calls. Reflection on any other class is denied,
  and JDK methods that find classes through a class loader they’re given, such as
  `Class.forName` and `MethodType.fromMethodDescriptorString`, get the sandbox’s own loader in
  place of one outside it.
- **Other ways to run code:** native libraries, starting processes, module layers,
  `ServiceLoader` and `ToolProvider` are denied, because each would run code the rules never see.

## What it doesn’t cover

- **Fields:** Chlorine rewrites method calls and mediates class loading, not field reads and
  writes. Rules redirect methods, so reading or writing a field isn’t redirected, and a shared or
  `java.base` class that exposes a public, mutable field (or a non-final `static`) can have it read
  and set from the sandbox. `setAccessible` and `privateLookupIn` stay sealed, so a class’s private
  fields are still its own, and field reflection and field method handles only work on the
  sandbox’s own classes, shared classes and `java.base`.
- **Shared code** is the host’s own code and runs without the rules.
- **The host class path:** classes that are also on the host’s class path can be reached there.
- **The JVM itself:** Java agents, JVM flags, attaching to the running JVM and native code that is
  already loaded are outside Chlorine. Run the JVM with `-XX:+DisableAttachMechanism` when that
  matters.

## How it is tested

Every escape route the project knows of is an attack class in `asm/src/test/attacks`, and the test
suite runs each one twice: once through a plain rewriting class loader, where it must reach the
original method, and once in a sandbox, where it must not. The [challenge](/chlorine/challenge/)
invites you to find a route they miss.
