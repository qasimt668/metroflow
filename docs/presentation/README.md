# MetroFlow class presentation

## Professor submission

- **[Download the submission ZIP](MetroFlow_Professor_Submission.zip)** — PowerPoint, matching PDF and a short project README.
- [PowerPoint with speaker notes](MetroFlow_Class_Presentation.pptx)
- [Matching slide PDF](MetroFlow_Class_Presentation.pdf)

This is the latest user-selected **12-slide blue presentation**. The PowerPoint
is preserved exactly as supplied; no slides were added, removed, or rewritten.
Numbering, speaker notes and the 12-page PDF were checked. The former 13-slide
version is replaced by this selected deck.

## Personal presentation preparation

These files are separate from the professor submission ZIP:

- [Speaking guide and professor questions — Word](MetroFlow_Speaking_Guide.docx)
- [Speaking guide and professor questions — PDF](MetroFlow_Speaking_Guide.pdf)

The guide follows the selected 12-slide order. Presenter View shows the existing
slide notes privately. The questions are preparation material.

## Demonstrations

- [Windows simulation ZIP](MetroFlow_Class_Simulations.zip) — Extract All, then open the HTML files in Edge or Chrome.
- [Saved classroom simulation](Classroom_Demo.html)
- [Complete runnable classroom example](Classroom_Demo.metro)
- [Busy-station comparison](../../decision-demo.html)

Slide 6 contains a valid network-body fragment. The complete example needs an
enclosing `network` block and a `run scenario` statement afterward. Its demand
identifier may differ from the slide; that name does not change its behavior.
With random demand off and the controller disabled, 20 passengers arrive at
07:00, board at 07:05 and complete at 07:10: 20 completed, zero unserved,
five minutes average queue wait.

Slide 11 is a separate 120-passenger experiment, `examples/adaptive.metro`:
80 completed in the baseline and 120 with the controller using two additional
spare buses. Both figures were rechecked against the interpreter.

Current decision support is deterministic model-based planning, not trained AI
or live traffic control. Physical collision detection and automatic stranded
passenger rescue are future work and are not claimed as implemented features.

Source: [repository](https://github.com/qasimt668/metroflow),
[language reference](../language.md), [decision support](../decision-support.md).
