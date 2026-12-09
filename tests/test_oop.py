from support import CliCase, ROOT, source

BUS='''class Bus extends Vehicle {
 private field reserve: int = 2;
 constructor(seats: int) { this.capacity=seats; this.route="R"; }
 method seats(): int { return this.capacity-this.reserve; }
 method grow(n: int): void { this.capacity=this.capacity+n; }
}'''

class ObjectTests(CliCase):
    def test_end_to_end_objects_and_templates(self):
        out,data=self.ok((ROOT/'examples/oop.metro').read_text())
        self.assertEqual(data['report'][0]['completed'],'90')
        self.assertIn('POLICY relief',out)
        self.assertIn('at=Hub',out)

    def test_classes_objects_and_methods_drive_real_capacity(self):
        _,data=self.ok(source(BUS,'object bus = new Bus(8); bus.grow(2); assert bus.seats()==8;', 'trip morning on R using bus at 07:01'))
        self.assertEqual(data['report'][0]['completed'],'10')

    def test_polymorphism_through_base_reference(self):
        defs=BUS+'''class Big extends Bus {
 constructor(n:int) { super(n); }
 override method seats(): int { return super.seats()+2; }
}'''
        self.ok(source(defs,'let b: Bus=new Big(20); assert b.seats()==20; assert b.capacity==20;'),'check')

    def test_interface_dispatch(self):
        defs='''interface Size { method seats(): int; }
class Carrier implements Size { method seats(): int { return 42; } }'''
        self.ok(source(defs,'let c: Size=new Carrier(); assert c.seats()==42;'),'check')

    def test_override_can_implement_interface(self):
        defs='interface I {method f():int;} class C implements I {override method f():int{return 2;}}'
        self.ok(source(defs,'let c:I=new C();assert c.f()==2;'),'check')

    def test_super_cannot_escape_as_an_object_value(self):
        self.bad(source('class B{} class C extends B {method f():B{return super;}}','let c:C=new C();c.f();'),'super must be used with a member')

    def test_primitive_names_are_reserved(self):
        for name in ['int','bool','string','void']:
            with self.subTest(name=name):self.bad(source('class '+name+'{}'),'reserved type')

    def test_string_growth_is_bounded(self):
        self.bad(source('','let text:string="x";while(true){text=text+text;}'),'computed string exceeds')

    def test_interface_inheritance_and_diamond(self):
        defs='''interface A1 { method f(): int; }
interface B1 extends A1 {} interface C1 extends A1 {} interface D1 extends B1,C1 {}
class Impl implements D1 { method f(): int { return 3; } }'''
        self.ok(source(defs,'let p: D1=new Impl(); assert p.f()==3;'),'check')

    def test_interface_contract_missing_and_wrong_signature(self):
        for body in ['', 'method f(n: int): int { return n; }', 'private method f(): int { return 1; }']:
            with self.subTest(body=body):self.bad(source('interface I { method f(): int; } class C implements I {'+body+'}'),"must implement 'f'")

    def test_conflicting_interface_signatures(self):
        self.bad(source('interface I { method f(): int; } interface J { method f(): bool; } interface K extends I,J {}'), 'incompatible interface method')

    def test_encapsulation(self):
        self.bad(source(BUS,'let bus: Bus=new Bus(10); bus.reserve=99;'),'private member')
        self.bad(source(BUS,'let bus: Bus=new Bus(10); assert bus.reserve==2;'),'private member')
        self.bad(source('class C { private method f(): int { return 2; } }','let c:C=new C(); c.f();'),'private member')

    def test_base_private_state_and_private_dispatch(self):
        defs='''class Base {
 private field n:int=4;
 private method f():int { return this.n; }
 method read():int { return this.f(); }
}
class Child extends Base { method f():int { return 99; } }'''
        self.ok(source(defs,'let b:Base=new Child(); assert b.read()==4;'),'check')

    def test_subclass_cannot_read_parent_private_field(self):
        self.bad(source(BUS+'class Child extends Bus { constructor(){super(10);} method steal():int{return this.reserve;} }','let b:Child=new Child(); b.steal();'),'private member')

    def test_static_reference_type_limits_visible_methods(self):
        defs='class Base {} class Child extends Base { method onlyChild():int{return 1;} }'
        self.bad(source(defs,'let p:Base=new Child(); p.onlyChild();'),"unknown method 'onlyChild'")

    def test_composition_and_object_identity(self):
        defs='''class Settings { field n:int; constructor(n:int){this.n=n;} }
class Holder { field config: Settings; constructor(c:Settings){this.config=c;} method get():int{return this.config.n;} }'''
        self.ok(source(defs,'let config:Settings=new Settings(7); let h:Holder=new Holder(config); config.n=9; assert h.get()==9; assert h.config==config;'),'check')

    def test_constructor_order_and_initializers(self):
        defs='''class Base { field x:int=2; constructor(n:int){this.x=n;} }
class Child extends Base { field y:int=this.x+1; constructor(){super(10);this.x=this.y+1;} }'''
        self.ok(source(defs,'let c:Child=new Child(); assert c.x==12; assert c.y==11;'),'check')

    def test_implicit_parent_constructor_requires_no_arguments(self):
        self.bad(source('class Base {constructor(n:int){}} class Child extends Base {}','let c:Child=new Child();'),'wrong argument count')

    def test_uninitialized_field(self):
        self.bad(source('class C {field n:int;}','let c:C=new C();'),"uninitialized field 'n'")
        self.bad(source('class C {field n:int=this.n;}','let c:C=new C();'),"uninitialized field 'n'")

    def test_default_constructor_and_independent_instances(self):
        self.ok(source('class C {field n:int=1;}','let a:C=new C(); let b:C=new C(); a.n=2; assert b.n==1; assert a!=b;'),'check')

    def test_types_checked_on_fields_variables_args_and_returns(self):
        tests=[(BUS,'let b:Bus=new Bus("bad");'),(BUS,'let b:Bus=new Bus(2); b.capacity="bad";'),('','let n:int="wrong";'),('class C{method f():int{return "bad";}}','let c:C=new C();c.f();'),('class C{method f():void{return 1;}}','let c:C=new C();c.f();')]
        for defs,setup in tests:
            with self.subTest(setup=setup):self.bad(source(defs,setup),'type mismatch')

    def test_nonvoid_method_must_return(self):
        self.bad(source('class C{method f():int{let x:int=1;}}','let c:C=new C();c.f();'),'ended without a return')

    def test_overrides_checked(self):
        self.bad(source('class C {override method f():int{return 1;}}'),'override has no accessible parent')
        self.bad(source('class B {method f():int{return 1;}} class C extends B {method f():bool{return true;}}'),'incompatible override')
        self.bad(source('class B {method f():int{return 1;}} class C extends B {private method f():int{return 2;}}'),'incompatible override')

    def test_no_field_hiding_or_overloading(self):
        self.bad(source('class C extends Vehicle {field capacity:int=2;}'),'inherited field')
        self.bad(source('class C{method f():int{return 1;} method f(n:int):int{return n;}}'),'overloading is not supported')

    def test_invalid_type_graphs(self):
        for defs,error in [('class C extends Missing {}','unknown type'),('class A1 extends B1{} class B1 extends A1{}','inheritance cycle'),('interface I extends J{} interface J extends I{}','inheritance cycle'),('interface I{} class C extends I{}','class must extend a class'),('class B{} class C implements B{}','expected interface')]:
            with self.subTest(defs=defs):self.bad(source(defs),error)

    def test_unknown_field_and_method(self):
        self.bad(source(BUS,'let b:Bus=new Bus(10); b.missing();'),'unknown method')
        self.bad(source(BUS,'let b:Bus=new Bus(10); b.missing=1;'),'unknown field')

    def test_null_and_interface_instantiation(self):
        self.ok(source('class C{}','let a:C=null; assert a==null;'),'check')
        self.bad(source('class C{field n:int=2;}','let c:C=null;assert c.n==2;'),'expected non-null object')
        self.bad(source('interface I {}','let i:I=new I();'),'cannot instantiate interface')

    def test_setup_control_flow_and_arithmetic(self):
        self.ok(source('','let n:int=0;let sum:int=0;while(n<5){sum=sum+n;n=n+1;}if(sum==10){assert true;}else{assert false;}assert !(sum!=10) && (sum/2==5);assert "a"+"b"=="ab";'),'check')

    def test_short_circuit(self):
        self.ok(source('','assert true || (1/0==1);assert !(false && (1/0==1));'),'check')

    def test_arithmetic_failure_and_assertion_diagnostics(self):
        self.bad(source('','let x:int=1/0;'),'arithmetic error')
        self.bad(source('','let x:int=2147483647+1;'),'arithmetic error')
        self.bad(source('','assert false;'),'object assertion failed')

    def test_bounded_loops_and_recursion(self):
        self.bad(source('','while(true){}'),'evaluation steps')
        self.bad(source('class C{method f():void{this.f();}}','let c:C=new C();c.f();'),'call depth')

    def test_domain_templates_use_same_validation(self):
        self.bad(source('class Bad extends Vehicle{constructor(){this.route="R";this.capacity=-1;}}','object bus=new Bad();'),'capacity must be positive')
        self.bad(source('class Bad extends Station{constructor(){this.berths=0;}}','object C=new Bad();'),'capacity and berths must be positive')
        self.bad(source('class Bad extends Policy{constructor(){this.trigger="typo";}}','object rule=new Bad();'),'unknown trigger')

    def test_domain_binding_aliases_rejected_but_let_aliases_allowed(self):
        self.bad(source(BUS,'object one=new Bus(10);object two=one;'),'multiple network bindings')
        self.ok(source(BUS,'object one=new Bus(10);let alias:Bus=one;alias.grow(1);assert one.capacity==11;'),'check')

    def test_helper_objects_are_not_network_entities(self):
        self.bad(source('class Helper {}','object h=new Helper();'),'binding requires a Vehicle, Station or Policy')
        self.ok(source('class Helper {}','let h:Helper=new Helper();'),'check')

    def test_duplicate_domain_names_and_type_names(self):
        self.bad(source(BUS,'object plain=new Bus(10);'),'duplicate name')
        self.bad(source('class Vehicle {}'),'duplicate or reserved type')
        self.bad(source('class C{} class C{}'),'duplicate or reserved type')

    def test_super_constructor_only_first(self):
        self.bad(source('class B{} class C extends B{constructor(){let n:int=0;super();}}','let c:C=new C();'),'only first in a constructor')

    def test_public_methods_and_parameter_shadowing(self):
        self.ok(source('class C{field n:int=1;public method f(n:int):int{return this.n+n;}}','let c:C=new C();assert c.f(2)==3;'),'check')
