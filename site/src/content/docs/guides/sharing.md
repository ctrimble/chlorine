---
title: Sharing with the sandbox
description: Let sandboxed code call the host’s classes with share(), and what strictSharing and hostLoader change.
---

Sandboxed code sees only `java.base` until you share more. `share(packages...)` lets it call the
host’s classes in those packages and their subpackages:

```java
Sandbox.builder()
    .share("com.example.api")
    ...
```

Replacement methods in your rules have to be in a shared package, or rewritten code can’t call
them. Chlorine’s own packages can’t be shared.

## Shared classes run outside the rules

Shared classes are loaded by the host, not the sandbox, and they aren’t rewritten. Sandboxed code
that calls a shared class runs the host’s code as it is. That is what makes sharing useful, and it
is also why a shared class that loads classes for sandboxed code would let it out.

## strictSharing

By default `build()` refuses a shared package that holds a class loader, creates one or defines
classes. The check reads class files, so it can’t see shared code that reaches a class loader
through reflection. To share code you trust anyway:

```java
Sandbox.builder()
    .share("com.example.plugins")
    .strictSharing(false)
    ...
```

## The host loader

Shared packages come from the loader that loaded Chlorine. To share classes from another loader,
such as a plugin or web application loader, name it:

```java
Sandbox.builder()
    .share("com.example.api")
    .hostLoader(pluginLoader)
    ...
```

The loader may hand out classes its parents defined; sandboxed code sees whatever class the host
loader returns for a shared name.

## Objects of classes you didn’t share

A shared class can hand sandboxed code an object whose class isn’t shared. Sandboxed code can use
it through a shared or `java.base` type, such as an interface it implements, but it can’t link to
its class by name, call its methods through reflection or method handles, or read its fields.
