# Agent harness

Runs Sam's AI agent (`app/src/main/java/com/example/samassist/agent`) on a desktop against
fake phone screens, with the same Gemma model and LiteRT-LM engine the app uses.
Use it to check prompt or tool changes before building the app.

Needs JDK 25 to run (the LiteRT-LM desktop library targets it) and the model file:

```bash
curl -L -o gemma-4-E2B-it.litertlm https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm
gradle run --args="$PWD/gemma-4-E2B-it.litertlm"        # all scenarios
gradle run --args="$PWD/gemma-4-E2B-it.litertlm 1"      # just scenario 1
```
