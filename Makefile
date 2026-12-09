.PHONY: build test demo viewer gui clean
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
clean:
	rm -rf build
