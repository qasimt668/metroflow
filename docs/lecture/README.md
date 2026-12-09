# MetroFlow language lecture chapter

An original textbook-style chapter for MetroFlow 0.5, with syntax, semantics,
transit declarations, policies, priorities, simulated concurrency, dwell time,
object-oriented programming, worked experiments, exercises and lecturer notes.

- [Editable Word document](MetroFlow_Language_Chapter.docx)
- [PDF copy](MetroFlow_Language_Chapter.pdf)
- [Runnable lecture examples](MetroFlow_Lecture_Examples.zip)

The lecturer appendix is optional and can be removed from the Word document
before distributing it to students. The chapter describes the implemented
language and its limits; it does not claim production transit-system readiness.

## Using the examples on Windows

Download and extract the project, install JDK 21 or newer, and launch
`start-gui.bat` as described in the repository's RUN_LOCALLY.md. Extract the
examples ZIP, copy a `.metro` file into the Studio editor, disable Random mode,
and click Run. Edit and rerun to compare the results.

The numbered files are complete examples. The `fragment_` files wrap teaching
fragments in runnable programs. Files beginning `error_` intentionally fail;
their expected diagnostics are recorded in verification.json. All 20 examples
were checked against the interpreter used to write the chapter. The JSON also
records observed metrics for the full simulations.

From Bash with JDK 21+, for example:

```sh
./metroflow check path/to/01_hello.metro
./metroflow run path/to/01_hello.metro
```

Source baseline: acf5c25ae3378c64efcfb4b766344273aa8a31a0 (MetroFlow 0.5).
The supplied book chapters informed only the teaching structure; their text and
attachments are not included.
