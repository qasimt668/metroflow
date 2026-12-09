# Object-oriented MetroFlow

## Program structure

Place classes and interfaces before `network`. Classes default to `extends Object`.
A class may extend one class and implement multiple interfaces. Interfaces may
extend multiple interfaces. Primitive names (`int`, `bool`, `string`, `void`) and
built-in class names cannot be redefined. Definitions can refer forward to types.
Inheritance cycles and incompatible interface diamonds are rejected even for
unused types.

```text
interface Seats { method seats(): int; }
class BaseBus extends Vehicle implements Seats {
  private field reserved: int = 2;
  constructor(line: string, count: int) {
    this.route = line;
    this.capacity = count;
  }
  method seats(): int { return this.capacity - this.reserved; }
}
class AccessibleBus extends BaseBus {
  constructor(line: string, count: int) {
    super(line, count);
    this.accessible = true;
  }
  override method seats(): int { return super.seats() + 2; }
}
```

OOP names are ASCII identifiers. Quoted strings remain available for station,
route and other ordinary transit names, and for constructor string arguments.

## Fields, constructors and access

Fields have syntax `[public|private] field NAME: TYPE [= EXPRESSION];`.
Public is the default. Fields cannot hide inherited fields. Field and method names
are separate; constructors cannot be private. There is no protected access.

Construction allocates an independent instance, runs parent construction first,
then that class's field initializers in declaration order, then its constructor
body. Initializers run for every instance. Constructor parameters are not in scope
inside field initializers; use `this` to read already initialized fields.
`super(args);` must be the first constructor statement. When omitted, a no-argument
parent construction is attempted. A class without a constructor has a no-argument
default constructor; constructors are not inherited or overloaded.

A field without an initializer must be assigned by construction. Reading it early
or leaving it uninitialized is an error. Built-in fields have defaults below.
Reference fields may explicitly be initialized to `null`; primitives may not.

Private members are accessible only to code declared in the owning class,
including when operating on another instance. Subclasses use parent methods to
access private parent state. Privacy is checked on every member access.

## Methods, interfaces and polymorphism

Methods use `[public|private] [override] method NAME(PARAMETERS): RETURN_TYPE { ... }`.
Parameters use `name: Type`. Interface bodies contain only public method signatures
ending in semicolons, without implementations. A concrete class must implement all
inherited interface contracts publicly, even if the class is never instantiated.

Method names cannot be overloaded. Overrides must preserve exact parameter and
return types and cannot reduce visibility. `override` is optional but, if present,
must match an accessible parent method or an interface contract. Covariant return
types, abstract classes, static members, generics and multiple class inheritance
are not provided.

Calls use `object.method(args)`. A reference's declared type controls which members
are visible; the actual object's class selects the implementation of a public
method. Private methods bind to their declaring class. `super.method(args)` calls
the parent implementation directly; `super` cannot escape as a stored value.

```text
let vehicle: BaseBus = new AccessibleBus("Blue", 60);
let carrier: Seats = vehicle;
assert carrier.seats() == 60;
```

A non-void method must execute a compatible `return expression;`. Void methods
may end without a return or execute `return;`. Returning values with incompatible
types is an error. Object fields and method arguments retain references, enabling
composition and shared configuration. `==`/`!=` compare object identity; string
comparison uses content.

## Setup, binding and freezing

Inside the network, use `setup { ... }` blocks. Statements require semicolons
except blocks, `if` and `while`. Each setup block has its own lexical scope.

```text
setup {
  object bus = new AccessibleBus("Blue", 60);
  let alias: BaseBus = bus;
  alias.capacity = 65;
  assert bus.capacity == 65;
}
```

`let NAME: TYPE = EXPRESSION;` creates an ordinary typed variable; no transit entity
is generated. `object NAME = EXPRESSION;` registers a network entity with that
identifier and infers the expression's type. The expression must yield a `Vehicle`,
`Station`, or `Policy` instance or subclass. Helpers use `let`, not `object`.
Network object bindings are only allowed during setup, not inside methods.

Domain data is read **after all setup blocks finish**. Subsequent changes through
aliases therefore affect the generated declaration. One instance cannot have two
network bindings, and duplicate names within a transit namespace are rejected.
Template references to routes, depots, stops, spares and trips are validated after
all ordinary and generated declarations exist; forward transit references work.

Generated station/vehicle declarations are appended to the respective ordinary
declaration lists. Generated policies precede explicit top-level policies, since
setup is inside the network. Equal-priority policies use this stable order.

Setup is evaluated on both `check` and `run` without external I/O. The result is
an ordinary transit model: the simulator does not invoke object methods during
boarding, dispatch or other simulation events. Policy subclasses configure the
existing rule engine; they do not introduce Java-style runtime callbacks.

## Expressions and control flow

Supported types are `int`, `bool`, `string`, class types, interface types, and
`void` for method returns. Locals and fields require declarations. Derived objects
are assignable to base classes and implemented interfaces. There are no implicit
numeric conversions, downcasts, reflection, arrays, collections or first-class
functions. Class/interface references accept null; member access on null fails.

Supported expressions, from lower to higher precedence:

1. `||`
2. `&&`
3. `==`, `!=`
4. `<`, `>`, `<=`, `>=`
5. `+`, `-`
6. `*`, `/`, `%`
7. Unary `!`, unary `-`
8. Member access, calls, construction and parentheses

Integer operations use signed 32-bit checked arithmetic; overflow and division by
zero report source errors. Integer division truncates toward zero. `+` concatenates
two strings; it does not implicitly convert other types. `&&` and `||` short-circuit.

Statements include assignments, method-call/expression statements, `return`,
`assert expression;`, lexical blocks, `if (condition) statement [else statement]`,
and `while (condition) statement`. Conditions and assertions must be booleans.
Local names can shadow enclosing scopes; duplicates in one scope are errors.
Methods have their own scopes and cannot implicitly access setup locals.

To bound accidental runaway setup, evaluation permits 100,000 steps, 128 nested
calls/constructor frames, 10,000 constructed instances and computed strings of
at most 1,000,000 characters. Inheritance paths are limited to 128 types. These
are implementation limits, not production-scale performance guarantees.

Type declarations, field/member signatures, overrides and interface contracts are
validated before evaluation. Executable bodies are checked when invoked, including
assignments, arguments and return values. An unused method body is not fully
statically type-checked by `check`. Errors include their source line and column.

## Built-in templates

All built-in fields are public. They remain subject to the same transit validation
as ordinary declarations after setup. Zero for an omitted processing rate or
cooldown means disabled/instantaneous; invalid negative values are rejected.

### Vehicle

| Field | Type | Default |
| --- | --- | --- |
| capacity | int | 0; must become positive before network binding |
| route | string | empty; required for scheduled vehicles |
| depot | string | empty; required for spares |
| spare | bool | false |
| accessible | bool | false |

A vehicle's generated name is its `object` binding. Set `spare=true` and `depot`
for a spare; otherwise `route` must name a declared route.

### Station

| Field | Type | Default |
| --- | --- | --- |
| capacity | int | 2147483647 |
| berths | int | 2147483647 |
| boarding_rate / alighting_rate | int | 0, instantaneous; otherwise passengers/minute |
| min_dwell | int | 0 seconds |
| max_dwell | int | 300 seconds |
| exit_time / transfer_time | int | 0 seconds |
| aging | int | 0, disabled; otherwise minutes |

### Policy

| Field | Type | Default |
| --- | --- | --- |
| priority / cooldown | int | 0; cooldown in minutes |
| trigger | string | `queue` |
| target | string | empty |
| threshold | int | 0 |
| action | string | `notify` |
| resource / route | string | empty |
| duration | int | 0 minutes |

Each bound Policy instance produces **one action**. Use separate Policy instances
or ordinary multi-action policy declarations for multiple actions. `trigger` must
be `queue`, `waiting`, `occupancy`, `outside`, `longest_wait`, `delayed` or `closed`.
`target` names the trigger's route, station or trip. Threshold is a count or minutes
for `longest_wait`/`delayed`; `closed` ignores it.

Action fields map to ordinary rules as follows:

| action | resource | route | duration |
| --- | --- | --- | --- |
| dispatch | spare vehicle name | destination route | unused |
| hold | trip name | unused | hold minutes |
| reroute | affected route | stop to bypass | unused |
| notify | notification message | unused | unused |

Policy interfaces are ordinary interfaces implemented by Policy subclasses.
They may require setup/configuration methods or getters, with the same dispatch
and privacy rules as any other interface. Their methods are not simulation hooks.
