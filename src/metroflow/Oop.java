package metroflow;

import java.util.*;

/** Typed object configuration language. No reflection, host execution, or external I/O. */
final class Oop {
  record Module(List<Def> definitions, List<Stmt> setup) {}

  record Param(Token at, String name, String type) {}

  record Field(Token at, String name, String type, Expr init, boolean hidden) {}

  record Method(
      Token at,
      String name,
      List<Param> params,
      String result,
      Block body,
      boolean hidden,
      boolean overriding) {}

  record Def(
      Token at,
      String name,
      String parent,
      List<String> interfaces,
      List<Field> fields,
      List<Method> methods,
      Method constructor,
      boolean contract) {}

  interface Expr {
    Token at();
  }

  record Literal(Token at, Object value, String type) implements Expr {}

  record Name(Token at, String name) implements Expr {}

  record Member(Token at, Expr object, String name) implements Expr {}

  record Call(Token at, Expr callee, List<Expr> args) implements Expr {}

  record Create(Token at, String type, List<Expr> args) implements Expr {}

  record Unary(Token at, String op, Expr operand) implements Expr {}

  record Binary(Token at, String op, Expr left, Expr right) implements Expr {}

  interface Stmt {
    Token at();
  }

  record Block(Token at, List<Stmt> body) implements Stmt {}

  record Let(Token at, String name, String type, Expr init, boolean export) implements Stmt {}

  record Assign(Token at, Expr target, Expr value) implements Stmt {}

  record Expression(Token at, Expr value) implements Stmt {}

  record Return(Token at, Expr value) implements Stmt {}

  record Branch(Token at, Expr condition, Stmt yes, Stmt no) implements Stmt {}

  record Loop(Token at, Expr condition, Stmt body) implements Stmt {}

  record Assert(Token at, Expr condition) implements Stmt {}

  static final class Reader {
    final Syntax x;

    Reader(Syntax x) {
      this.x = x;
    }

    String identifier() {
      Token t = x.peek();
      if (t.quoted()
          || !t.text().matches("[A-Za-z_][A-Za-z_0-9]*")
          || Set.of("this", "super", "true", "false", "null", "new").contains(t.text()))
        throw new LanguageError(t, "expected object-language identifier");
      return x.name();
    }

    Def definition() {
      Token at = x.peek();
      boolean contract = x.take("interface");
      if (!contract) x.need("class");
      String name = identifier(), parent = "Object";
      var interfaces = new ArrayList<String>();
      if (x.take("extends")) {
        if (contract) {
          do {
            interfaces.add(identifier());
          } while (x.take(","));
        } else parent = identifier();
      }
      if (x.take("implements")) {
        if (contract) throw new LanguageError(at, "interface uses extends, not implements");
        do {
          interfaces.add(identifier());
        } while (x.take(","));
      }
      x.need("{");
      var fields = new ArrayList<Field>();
      var methods = new ArrayList<Method>();
      Method constructor = null;
      while (!x.take("}")) {
        Token t = x.peek();
        boolean hidden = x.take("private");
        if (!hidden) x.take("public");
        boolean override = x.take("override");
        if (x.take("field")) {
          if (contract || override)
            throw new LanguageError(t, "fields are only allowed in classes");
          String n = identifier();
          x.need(":");
          String type = identifier();
          Expr init = x.take("=") ? expr() : null;
          x.need(";");
          fields.add(new Field(t, n, type, init, hidden));
        } else if (x.take("constructor")) {
          if (contract || hidden || override || constructor != null)
            throw new LanguageError(t, "invalid or duplicate constructor");
          constructor = new Method(t, "constructor", params(), "void", block(), false, false);
        } else {
          x.need("method");
          String n = identifier();
          var params = params();
          x.need(":");
          String result = identifier();
          Block body = null;
          if (contract) {
            if (hidden || override)
              throw new LanguageError(t, "interface methods must be public signatures");
            x.need(";");
          } else body = block();
          methods.add(new Method(t, n, params, result, body, hidden, override));
        }
      }
      return new Def(
          at, name, parent, List.copyOf(interfaces), fields, methods, constructor, contract);
    }

    List<Param> params() {
      x.need("(");
      var list = new ArrayList<Param>();
      if (!x.take(")")) {
        do {
          Token t = x.peek();
          String n = identifier();
          x.need(":");
          list.add(new Param(t, n, identifier()));
        } while (x.take(","));
        x.need(")");
      }
      return List.copyOf(list);
    }

    Block block() {
      Token at = x.need("{");
      var body = new ArrayList<Stmt>();
      while (!x.take("}")) body.add(statement());
      return new Block(at, List.copyOf(body));
    }

    Stmt statement() {
      Token t = x.peek();
      if (x.at("{")) return block();
      if (x.take("object")) {
        String n = identifier();
        x.need("=");
        Expr v = expr();
        x.need(";");
        return new Let(t, n, null, v, true);
      }
      if (x.take("let")) {
        String n = identifier();
        x.need(":");
        String type = identifier();
        x.need("=");
        Expr v = expr();
        x.need(";");
        return new Let(t, n, type, v, false);
      }
      if (x.take("return")) {
        Expr v = x.at(";") ? null : expr();
        x.need(";");
        return new Return(t, v);
      }
      if (x.take("assert")) {
        Expr condition = expr();
        x.need(";");
        return new Assert(t, condition);
      }
      if (x.take("if")) {
        x.need("(");
        Expr c = expr();
        x.need(")");
        Stmt yes = statement(), no = x.take("else") ? statement() : null;
        return new Branch(t, c, yes, no);
      }
      if (x.take("while")) {
        x.need("(");
        Expr c = expr();
        x.need(")");
        return new Loop(t, c, statement());
      }
      Expr e = expr();
      if (x.take("=")) {
        Expr v = expr();
        x.need(";");
        return new Assign(t, e, v);
      }
      x.need(";");
      return new Expression(t, e);
    }

    Expr expr() {
      return binary(0);
    }

    static final List<Set<String>> OPS =
        List.of(
            Set.of("||"),
            Set.of("&&"),
            Set.of("==", "!="),
            Set.of("<", ">", "<=", ">="),
            Set.of("+", "-"),
            Set.of("*", "/", "%"));

    Expr binary(int level) {
      if (level == OPS.size()) return unary();
      Expr e = binary(level + 1);
      while (!x.peek().quoted() && OPS.get(level).contains(x.peek().text())) {
        Token op = x.peek();
        x.pos++;
        e = new Binary(op, op.text(), e, binary(level + 1));
      }
      return e;
    }

    Expr unary() {
      if (x.at("-") || x.at("!")) {
        Token op = x.peek();
        x.pos++;
        return new Unary(op, op.text(), unary());
      }
      return postfix();
    }

    Expr postfix() {
      Expr e = primary();
      while (true) {
        if (x.take(".")) {
          Token t = x.peek();
          e = new Member(t, e, identifier());
        } else if (x.at("(")) e = new Call(e.at(), e, args());
        else break;
      }
      return e;
    }

    List<Expr> args() {
      x.need("(");
      var list = new ArrayList<Expr>();
      if (!x.take(")")) {
        do {
          list.add(expr());
        } while (x.take(","));
        x.need(")");
      }
      return List.copyOf(list);
    }

    Expr primary() {
      Token t = x.peek();
      if (x.take("new")) {
        String type = identifier();
        return new Create(t, type, args());
      }
      if (x.take("(")) {
        Expr e = expr();
        x.need(")");
        return e;
      }
      if (t.quoted()) {
        x.pos++;
        return new Literal(t, t.text(), "string");
      }
      if (x.take("true")) return new Literal(t, true, "bool");
      if (x.take("false")) return new Literal(t, false, "bool");
      if (x.take("null")) return new Literal(t, null, "null");
      if (t.text().matches("[0-9]+")) return new Literal(t, x.integer(), "int");
      if (x.take("this")) return new Name(t, "this");
      if (x.take("super")) return new Name(t, "super");
      return new Name(t, identifier());
    }
  }

  record Val(Object value, String type) {}

  record Slot(String type, Val value) {}

  record OwnedField(Def owner, Field field) {}

  record OwnedMethod(Def owner, Method method) {}

  record SuperRef(Obj self, String parent) {}

  record Export(Token at, String name, Obj object) {}

  static final Object UNSET = new Object();
  static final Val VOID = new Val(null, "void");

  static final class Obj {
    final String type;
    final Map<String, Val> fields = new LinkedHashMap<>();

    Obj(String type) {
      this.type = type;
    }
  }

  static final class Env {
    final Env parent;
    final Obj self;
    final Def owner;
    final Map<String, Slot> vars = new HashMap<>();

    Env(Env parent, Obj self, Def owner) {
      this.parent = parent;
      this.self = self;
      this.owner = owner;
    }

    Env scope() {
      return new Env(this, self, owner);
    }

    Env locate(String name) {
      for (Env e = this; e != null; e = e.parent) if (e.vars.containsKey(name)) return e;
      return null;
    }
  }

  static final class Returned extends RuntimeException {
    final Val value;

    Returned(Val value) {
      super(null, null, false, false);
      this.value = value;
    }
  }

  static final class Engine {
    final Map<String, Def> types = new LinkedHashMap<>();
    final List<Export> exports = new ArrayList<>();
    int steps, depth, instances;
    final Token builtin = new Token("", 1, 1, false);

    Engine(Module module) {
      root("Object", Map.of());
      root(
          "Vehicle",
          fields("capacity", 0, "route", "", "depot", "", "spare", false, "accessible", false));
      root(
          "Station",
          fields(
              "capacity",
              Integer.MAX_VALUE,
              "berths",
              Integer.MAX_VALUE,
              "boarding_rate",
              0,
              "alighting_rate",
              0,
              "min_dwell",
              0,
              "max_dwell",
              300,
              "exit_time",
              0,
              "transfer_time",
              0,
              "aging",
              0));
      root(
          "Policy",
          fields(
              "priority",
              0,
              "cooldown",
              0,
              "trigger",
              "queue",
              "target",
              "",
              "threshold",
              0,
              "action",
              "notify",
              "resource",
              "",
              "route",
              "",
              "duration",
              0));
      for (var d : module.definitions())
        if (Set.of("int", "bool", "string", "void").contains(d.name())
            || types.putIfAbsent(d.name(), d) != null)
          fail(d.at(), "duplicate or reserved type '" + d.name() + "'");
      for (var d : types.values()) validateGraph(d, new HashSet<>(), new HashSet<>());
      for (var d : types.values()) validateDefinition(d);
    }

    static Map<String, Object> fields(Object... pairs) {
      var m = new LinkedHashMap<String, Object>();
      for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]);
      return m;
    }

    void root(String name, Map<String, Object> defaults) {
      var fs = new ArrayList<Field>();
      for (var e : defaults.entrySet()) {
        String t =
            e.getValue() instanceof Integer
                ? "int"
                : e.getValue() instanceof Boolean ? "bool" : "string";
        fs.add(new Field(builtin, e.getKey(), t, new Literal(builtin, e.getValue(), t), false));
      }
      types.put(
          name,
          new Def(
              builtin,
              name,
              name.equals("Object") ? null : "Object",
              List.of(),
              fs,
              List.of(),
              null,
              false));
    }

    void fail(Token t, String message) {
      throw new LanguageError(t, message);
    }

    Def type(String name, Token at) {
      var d = types.get(name);
      if (d == null) fail(at, "unknown type '" + name + "'");
      return d;
    }

    void validType(String name, Token at, boolean allowVoid) {
      if (Set.of("int", "bool", "string").contains(name) || (allowVoid && name.equals("void")))
        return;
      type(name, at);
    }

    void validateGraph(Def d, Set<String> visiting, Set<String> done) {
      if (done.contains(d.name())) return;
      if (visiting.size() >= 128) fail(d.at(), "type hierarchy depth exceeded 128");
      if (!visiting.add(d.name())) fail(d.at(), "inheritance cycle at '" + d.name() + "'");
      if (!d.contract() && d.parent() != null) {
        var parent = type(d.parent(), d.at());
        if (parent.contract()) fail(d.at(), "a class must extend a class");
        validateGraph(parent, visiting, done);
      }
      for (String name : d.interfaces()) {
        var inter = type(name, d.at());
        if (!inter.contract()) fail(d.at(), "expected interface '" + name + "'");
        validateGraph(inter, visiting, done);
      }
      visiting.remove(d.name());
      done.add(d.name());
    }

    OwnedField field(String name, String member) {
      Def d = types.get(name);
      if (d == null || d.contract()) return null;
      for (var f : d.fields()) if (f.name().equals(member)) return new OwnedField(d, f);
      return d.parent() == null ? null : field(d.parent(), member);
    }

    OwnedMethod method(String name, String member) {
      Def d = types.get(name);
      if (d == null) return null;
      for (var m : d.methods()) if (m.name().equals(member)) return new OwnedMethod(d, m);
      if (!d.contract() && d.parent() != null) {
        var found = method(d.parent(), member);
        if (found != null) return found;
      }
      if (d.contract())
        for (var inter : d.interfaces()) {
          var found = method(inter, member);
          if (found != null) return found;
        }
      return null;
    }

    boolean same(Method a, Method b) {
      return a.result().equals(b.result())
          && a.params().stream()
              .map(Param::type)
              .toList()
              .equals(b.params().stream().map(Param::type).toList());
    }

    void parameters(Method m) {
      var names = new HashSet<String>();
      for (var p : m.params()) {
        validType(p.type(), p.at(), false);
        if (!names.add(p.name())) fail(p.at(), "duplicate parameter '" + p.name() + "'");
      }
      validType(m.result(), m.at(), true);
    }

    void contracts(String name, Map<String, Method> out) {
      var d = types.get(name);
      for (String inter : d.interfaces()) {
        contracts(inter, out);
        for (var m : allMethods(inter)) {
          var prev = out.putIfAbsent(m.name(), m);
          if (prev != null && !same(prev, m))
            fail(d.at(), "incompatible interface method '" + m.name() + "'");
        }
      }
      if (!d.contract() && d.parent() != null) contracts(d.parent(), out);
    }

    List<Method> allMethods(String name) {
      var d = types.get(name);
      var all = new ArrayList<Method>(d.methods());
      if (d.contract()) for (var i : d.interfaces()) all.addAll(allMethods(i));
      return all;
    }

    void validateDefinition(Def d) {
      var fields = new HashSet<String>();
      for (var f : d.fields()) {
        validType(f.type(), f.at(), false);
        if (!fields.add(f.name())
            || (!d.contract() && d.parent() != null && field(d.parent(), f.name()) != null))
          fail(f.at(), "duplicate or inherited field '" + f.name() + "'");
      }
      var required = new LinkedHashMap<String, Method>();
      contracts(d.name(), required);
      var methods = new HashSet<String>();
      for (var m : d.methods()) {
        parameters(m);
        if (!methods.add(m.name()))
          fail(m.at(), "duplicate method '" + m.name() + "' (overloading is not supported)");
        var parent = d.parent() == null ? null : method(d.parent(), m.name());
        if (m.overriding()
            && (parent == null || parent.method().hidden())
            && !required.containsKey(m.name()))
          fail(m.at(), "override has no accessible parent method '" + m.name() + "'");
        if (parent != null
            && !parent.method().hidden()
            && (!same(m, parent.method()) || m.hidden()))
          fail(m.at(), "incompatible override '" + m.name() + "'");
      }
      if (d.constructor() != null) parameters(d.constructor());
      // Include inherited interface signatures when checking diamond contracts.
      if (d.contract())
        for (var m : d.methods()) {
          var prev = required.get(m.name());
          if (prev != null && !same(prev, m))
            fail(m.at(), "incompatible interface method '" + m.name() + "'");
        }
      else
        for (var entry : required.entrySet()) {
          var implementation = method(d.name(), entry.getKey());
          if (implementation == null
              || implementation.method().hidden()
              || !same(implementation.method(), entry.getValue()))
            fail(d.at(), "class '" + d.name() + "' must implement '" + entry.getKey() + "'");
        }
    }

    boolean subtype(String actual, String wanted) {
      if (actual.equals(wanted)) return true;
      Def d = types.get(actual);
      if (d == null) return false;
      if (d.parent() != null && subtype(d.parent(), wanted)) return true;
      for (String i : d.interfaces()) if (subtype(i, wanted)) return true;
      return false;
    }

    Val cast(Val value, String wanted, Token at) {
      if (value.type().equals(wanted)
          || subtype(value.type(), wanted)
          || (value.value() == null && value.type().equals("null") && types.containsKey(wanted)))
        return new Val(value.value(), wanted);
      fail(at, "type mismatch: expected " + wanted + ", found " + value.type());
      return VOID;
    }

    void tick(Token at) {
      if (++steps > 100000) fail(at, "object setup exceeded 100000 evaluation steps");
    }

    void enter(Token at) {
      if (++depth > 128) fail(at, "object call depth exceeded 128");
    }

    boolean bool(Val v, Token at) {
      return (Boolean) cast(v, "bool", at).value();
    }

    int number(Val v, Token at) {
      return (Integer) cast(v, "int", at).value();
    }

    Obj object(Val v, Token at) {
      if (!(v.value() instanceof Obj)) fail(at, "expected non-null object");
      return (Obj) v.value();
    }

    void access(boolean hidden, Def owner, Env env, Token at) {
      if (hidden && (env.owner == null || !env.owner.name().equals(owner.name())))
        fail(at, "private member of '" + owner.name() + "'");
    }

    Env parameters(Obj self, Def owner, Method method, List<Val> args, Token at) {
      if (args.size() != method.params().size())
        fail(at, "wrong argument count for '" + method.name() + "'");
      var env = new Env(null, self, owner);
      for (int i = 0; i < args.size(); i++) {
        var p = method.params().get(i);
        env.vars.put(p.name(), new Slot(p.type(), cast(args.get(i), p.type(), at)));
      }
      return env;
    }

    List<Val> arguments(List<Expr> args, Env env) {
      var vals = new ArrayList<Val>();
      for (var a : args) vals.add(eval(a, env));
      return vals;
    }

    List<Def> lineage(String name) {
      var list = new ArrayList<Def>();
      var d = types.get(name);
      if (d.parent() != null) list.addAll(lineage(d.parent()));
      list.add(d);
      return list;
    }

    Obj construct(String name, List<Val> args, Token at) {
      if (++instances > 10000) fail(at, "object count exceeded 10000");
      var d = type(name, at);
      if (d.contract()) fail(at, "cannot instantiate interface '" + name + "'");
      var obj = new Obj(name);
      for (var cls : lineage(name))
        for (var f : cls.fields()) obj.fields.put(f.name(), new Val(UNSET, f.type()));
      initialize(obj, d, args, at);
      for (var e : obj.fields.entrySet())
        if (e.getValue().value() == UNSET)
          fail(at, "uninitialized field '" + e.getKey() + "' in " + name);
      return obj;
    }

    void initialize(Obj self, Def d, List<Val> args, Token at) {
      enter(at);
      try {
        Method ctor = d.constructor();
        Env env;
        if (ctor == null) {
          if (!args.isEmpty())
            fail(at, "wrong argument count for default constructor of " + d.name());
          env = new Env(null, self, d);
        } else env = parameters(self, d, ctor, args, at);
        List<Stmt> body = ctor == null ? List.of() : ctor.body().body();
        int skip = 0;
        List<Val> parentArgs = List.of();
        if (!body.isEmpty()
            && body.get(0) instanceof Expression e
            && e.value() instanceof Call c
            && c.callee() instanceof Name n
            && n.name().equals("super")) {
          parentArgs = arguments(c.args(), env);
          skip = 1;
        }
        if (d.parent() != null) initialize(self, types.get(d.parent()), parentArgs, at);
        else if (skip != 0) fail(at, "Object has no parent constructor");
        for (var f : d.fields())
          if (f.init() != null)
            self.fields.put(
                f.name(), cast(eval(f.init(), new Env(null, self, d)), f.type(), f.at()));
        try {
          for (int i = skip; i < body.size(); i++) exec(body.get(i), env);
        } catch (Returned r) {
          cast(r.value, "void", at);
        }
      } finally {
        depth--;
      }
    }

    Val invoke(OwnedMethod selected, Obj self, List<Val> args, Token at) {
      enter(at);
      try {
        var m = selected.method();
        var env = parameters(self, selected.owner(), m, args, at);
        try {
          exec(m.body(), env);
        } catch (Returned r) {
          return cast(r.value, m.result(), at);
        }
        if (!m.result().equals("void"))
          fail(m.at(), "method '" + m.name() + "' ended without a return");
        return VOID;
      } finally {
        depth--;
      }
    }

    Val receiver(Expr expr, Env env) {
      if (expr instanceof Name n && n.name().equals("super")) {
        if (env.self == null || env.owner.parent() == null)
          fail(expr.at(), "super has no parent here");
        return new Val(new SuperRef(env.self, env.owner.parent()), env.owner.parent());
      }
      return eval(expr, env);
    }

    Val eval(Expr expr, Env env) {
      tick(expr.at());
      try {
        if (expr instanceof Literal e) return new Val(e.value(), e.type());
        if (expr instanceof Name e) {
          if (e.name().equals("this")) {
            if (env.self == null) fail(e.at(), "this is only valid in an object");
            return new Val(env.self, env.owner.name());
          }
          if (e.name().equals("super")) {
            fail(e.at(), "super must be used with a member or parent constructor");
            return VOID;
          }
          var scope = env.locate(e.name());
          if (scope == null) fail(e.at(), "unknown variable '" + e.name() + "'");
          return scope.vars.get(e.name()).value();
        }
        if (expr instanceof Create e)
          return new Val(construct(e.type(), arguments(e.args(), env), e.at()), e.type());
        if (expr instanceof Member e) {
          Val receiver = receiver(e.object(), env);
          Obj obj = receiver.value() instanceof SuperRef s ? s.self() : object(receiver, e.at());
          var f = field(receiver.type(), e.name());
          if (f == null) fail(e.at(), "unknown field '" + e.name() + "' on " + receiver.type());
          access(f.field().hidden(), f.owner(), env, e.at());
          Val v = obj.fields.get(e.name());
          if (v.value() == UNSET) fail(e.at(), "uninitialized field '" + e.name() + "'");
          return v;
        }
        if (expr instanceof Call e) {
          if (!(e.callee() instanceof Member))
            fail(
                e.at(),
                "methods require an object receiver; super(...) is only first in a constructor");
          var member = (Member) e.callee();
          Val receiver = receiver(member.object(), env);
          boolean parent = receiver.value() instanceof SuperRef;
          Obj self = parent ? ((SuperRef) receiver.value()).self() : object(receiver, e.at());
          var known = method(receiver.type(), member.name());
          if (known == null)
            fail(e.at(), "unknown method '" + member.name() + "' on " + receiver.type());
          access(known.method().hidden(), known.owner(), env, e.at());
          var selected =
              parent || known.method().hidden() ? known : method(self.type, member.name());
          return invoke(selected, self, arguments(e.args(), env), e.at());
        }
        if (expr instanceof Unary e) {
          Val v = eval(e.operand(), env);
          return e.op().equals("!")
              ? new Val(!bool(v, e.at()), "bool")
              : new Val(Math.negateExact(number(v, e.at())), "int");
        }
        var e = (Binary) expr;
        Val a = eval(e.left(), env);
        if (e.op().equals("&&"))
          return new Val(bool(a, e.at()) && bool(eval(e.right(), env), e.at()), "bool");
        if (e.op().equals("||"))
          return new Val(bool(a, e.at()) || bool(eval(e.right(), env), e.at()), "bool");
        Val b = eval(e.right(), env);
        if (e.op().equals("==") || e.op().equals("!=")) {
          boolean refs =
              (a.value() instanceof Obj || a.value() == null)
                  && (b.value() instanceof Obj || b.value() == null);
          if (!refs && !a.type().equals(b.type()))
            fail(e.at(), "equality operands have incompatible types");
          boolean same = refs ? a.value() == b.value() : Objects.equals(a.value(), b.value());
          return new Val(e.op().equals("==") == same, "bool");
        }
        if (e.op().equals("+") && a.type().equals("string") && b.type().equals("string")) {
          if ((long) ((String) a.value()).length() + ((String) b.value()).length() > 1000000)
            fail(e.at(), "computed string exceeds 1000000 characters");
          return new Val((String) a.value() + (String) b.value(), "string");
        }
        int left = number(a, e.at()), right = number(b, e.at());
        return switch (e.op()) {
          case "+" -> new Val(Math.addExact(left, right), "int");
          case "-" -> new Val(Math.subtractExact(left, right), "int");
          case "*" -> new Val(Math.multiplyExact(left, right), "int");
          case "/" -> {
            if (left == Integer.MIN_VALUE && right == -1)
              throw new ArithmeticException("integer overflow");
            yield new Val(left / right, "int");
          }
          case "%" -> new Val(left % right, "int");
          case "<" -> new Val(left < right, "bool");
          case ">" -> new Val(left > right, "bool");
          case "<=" -> new Val(left <= right, "bool");
          case ">=" -> new Val(left >= right, "bool");
          default -> throw new IllegalStateException("operator");
        };
      } catch (ArithmeticException error) {
        fail(expr.at(), "arithmetic error: " + error.getMessage());
        return VOID;
      }
    }

    void exec(Stmt stmt, Env env) {
      tick(stmt.at());
      if (stmt instanceof Block s) {
        var local = env.scope();
        for (var child : s.body()) exec(child, local);
      } else if (stmt instanceof Let s) {
        if (env.vars.containsKey(s.name())) fail(s.at(), "duplicate variable '" + s.name() + "'");
        Val value = eval(s.init(), env);
        String declared = s.type() == null ? value.type() : s.type();
        validType(declared, s.at(), false);
        value = cast(value, declared, s.at());
        env.vars.put(s.name(), new Slot(declared, value));
        if (s.export()) {
          if (env.self != null) fail(s.at(), "object network bindings are only valid in setup");
          exports.add(new Export(s.at(), s.name(), object(value, s.at())));
        }
      } else if (stmt instanceof Assign s) {
        // Resolve the receiver once before evaluating the RHS, including calls with side effects.
        if (s.target() instanceof Name n) {
          Env target = env.locate(n.name());
          if (target == null) fail(s.at(), "unknown assignment variable '" + n.name() + "'");
          var slot = target.vars.get(n.name());
          target.vars.put(
              n.name(), new Slot(slot.type(), cast(eval(s.value(), env), slot.type(), s.at())));
        } else if (s.target() instanceof Member m) {
          Val receiver = receiver(m.object(), env);
          Obj obj =
              receiver.value() instanceof SuperRef ref ? ref.self() : object(receiver, s.at());
          var f = field(receiver.type(), m.name());
          if (f == null) fail(m.at(), "unknown field '" + m.name() + "'");
          access(f.field().hidden(), f.owner(), env, m.at());
          obj.fields.put(m.name(), cast(eval(s.value(), env), f.field().type(), s.at()));
        } else fail(s.at(), "invalid assignment target");
      } else if (stmt instanceof Expression s) eval(s.value(), env);
      else if (stmt instanceof Return s)
        throw new Returned(s.value() == null ? VOID : eval(s.value(), env));
      else if (stmt instanceof Assert s) {
        if (!bool(eval(s.condition(), env), s.at())) fail(s.at(), "object assertion failed");
      } else if (stmt instanceof Branch s) {
        if (bool(eval(s.condition(), env), s.at())) exec(s.yes(), env);
        else if (s.no() != null) exec(s.no(), env);
      } else if (stmt instanceof Loop s)
        while (bool(eval(s.condition(), env), s.at())) exec(s.body(), env.scope());
    }

    void run(Module module) {
      var env = new Env(null, null, null);
      try {
        for (var stmt : module.setup()) exec(stmt, env);
      } catch (Returned r) {
        fail(builtin, "return is only allowed in methods and constructors");
      }
    }

    int integer(Obj obj, String key) {
      return (Integer) obj.fields.get(key).value();
    }

    String string(Obj obj, String key) {
      return (String) obj.fields.get(key).value();
    }

    boolean flag(Obj obj, String key) {
      return (Boolean) obj.fields.get(key).value();
    }
  }

  static Program expand(Program p) {
    var engine = new Engine(p.objects());
    engine.run(p.objects());
    var stations = new ArrayList<>(p.stations());
    var vehicles = new ArrayList<>(p.vehicles());
    var policies = new ArrayList<Policy>();
    var seen = Collections.newSetFromMap(new IdentityHashMap<Obj, Boolean>());
    for (var export : engine.exports) {
      var o = export.object();
      var t = export.at();
      String name = export.name();
      if (!seen.add(o)) engine.fail(t, "one object cannot have multiple network bindings");
      if (engine.subtype(o.type, "Vehicle"))
        vehicles.add(
            new Vehicle(
                t,
                name,
                engine.flag(o, "spare") ? engine.string(o, "depot") : engine.string(o, "route"),
                engine.flag(o, "spare"),
                engine.integer(o, "capacity"),
                engine.flag(o, "accessible")));
      else if (engine.subtype(o.type, "Station"))
        stations.add(
            new Station(
                t,
                name,
                engine.integer(o, "capacity"),
                engine.integer(o, "berths"),
                engine.integer(o, "boarding_rate"),
                engine.integer(o, "alighting_rate"),
                engine.integer(o, "min_dwell"),
                engine.integer(o, "max_dwell"),
                engine.integer(o, "exit_time"),
                engine.integer(o, "transfer_time"),
                engine.integer(o, "aging")));
      else if (engine.subtype(o.type, "Policy"))
        policies.add(
            new Policy(
                t,
                name,
                engine.integer(o, "priority"),
                new Trigger(
                    engine.string(o, "trigger"),
                    engine.string(o, "target"),
                    engine.integer(o, "threshold")),
                List.of(
                    new Action(
                        engine.string(o, "action"),
                        engine.string(o, "resource"),
                        engine.string(o, "route"),
                        engine.integer(o, "duration"))),
                policies.size(),
                engine.integer(o, "cooldown")));
      else
        engine.fail(
            t, "object binding requires a Vehicle, Station or Policy; use let for helper objects");
    }
    policies.addAll(p.policies());
    var ordered = new ArrayList<Policy>();
    for (var r : policies)
      ordered.add(
          new Policy(
              r.at(),
              r.name(),
              r.priority(),
              r.trigger(),
              r.actions(),
              ordered.size(),
              r.cooldown()));
    return new Program(
        p.name(),
        stations,
        p.depots(),
        p.routes(),
        vehicles,
        p.trips(),
        p.demands(),
        p.events(),
        ordered,
        p.scenario(),
        p.start(),
        p.end(),
        p.objects(), p.control());
  }
}
