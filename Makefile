.PHONY: build test demo viewer gui benchmark clean
JDK_BIN := $(if $(JAVA_HOME),$(JAVA_HOME)/bin/,$(if $(wildcard /workspace/toolchains/jdk-21/bin/java),/workspace/toolchains/jdk-21/bin/,))
build:
	./metroflow --help
test: build
	python3 -m unittest discover -s tests -v
demo:
	./metroflow run examples/oop.metro
viewer:
	./metroflow run examples/visual_demo.metro --html build/demo.html --compare examples/visual_baseline.metro
gui:
	./metroflow gui --open
benchmark: build
	"$(JDK_BIN)javac" --release 21 -cp build/classes -d build/classes benchmarks/Benchmark.java
	"$(JDK_BIN)java" -ea -cp build/classes metroflow.Benchmark
clean:
	rm -rf build
