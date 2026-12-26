# FieldLab — authorized DeepSeek Max live stress (QA only)

Compile/check routes and the local host PDF feature without a credential or network:

```bash
bash qa/live/host/run-max-document-stress.sh ../spark_302/out/work/app.jar --preflight /tmp/fieldlab-compile
```

Set `SPARK_STRESS_OVERLAY=1` to compile the current changed production sources over the exact 3.0.2 base; alternatively supply the exact later integrated candidate JAR. Actual paid cases require explicit authorization; pass the approved key only on program stdin, not as argv, environment, command/script text, logs or files. The case arguments are `pdf` or `slides`, each with a fresh output directory as the third script argument. The fixed endpoint is Lachuga's chat completion API, fixed requested model `deepseek-v4.1-flash-1214`, requested reasoning `max`. One model request per case, no model fallback, no catalogue call and no external content. Host telemetry reports supplied/returned reasoning, duration, first text, visible text chunk count, input/output token usage if returned, truncation and model-conflict flag. It never stores thought text or raw provider output.

The PDF case enters the production ChatArtifact path. If the JVM host is missing the Android PdfDocument implementation (known SDK stub), it still validates the exact complete model draft and retains its unchanged Markdown and production-parsed export plan. The actual production PDF creation is attempted and the absence of an Android artifact descriptor is explicit. ReportLab then independently renders only that parsed content, without stretching, adding filler, or adding pages of its own. Poppler and PyPDF inspect actual PDF bytes: 8–12 physical pages, at least 3,000 extracted words, at least 70 words/page, required topics and all demonstrated synthetic values. An undersized or incomplete file is saved as a partial and the test fails; it is not counted as an Android export.

Slides use the actual production HTML file writer, materialization and descriptor SHA verification. The checker requires exactly eight nonempty semantic section.slide elements, a heading and substantial content in each, topic coverage and no active/external content. This is a static HTML slide presentation, not PPTX. A valid but incomplete document is retained with failed semantic verification. The physical Samsung UI, native PDF renderer and on-device performance are not represented by this host stress test.
