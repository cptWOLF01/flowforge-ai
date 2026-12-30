# Local workflow generation

The optional planner uses [Qwen3-4B-Instruct-2507](https://huggingface.co/Qwen/Qwen3-4B-Instruct-2507), an Apache-2.0 model, in the [Unsloth Q4_K_M quantization](https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/tree/a06e946bb6b655725eafa393f4a9745d460374c9). The [llama.cpp server](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md) runs on CPU with six threads, one inference slot, a 4,096-token context and a 5 GiB container memory limit. The tested Docker Desktop VM had approximately 11.5 GiB available for all containers.

## Build and refine a draft

Describe the trigger, input fields, decision and desired result for each path. For example, try “Webhook, if amount exceeds 100 then Slack and Discord otherwise log”. In the preview, use **Refine this draft** and **Apply change**. Try “Change the threshold to 350” and then “Add Discord on the false branch”. **Undo change** restores the previous preview. Test with amounts of 350 and 351 to check both paths before saving.

Both local providers can edit a single numeric threshold, swap Slack and Discord, add a notification or log, and change a manual or scheduled trigger to a daily or weekday schedule. A schedule needs its own source of data. Use a webhook for incoming events. When the destination path is ambiguous, specify the true or false branch.

Qwen can also revise field mappings and other steps using the current draft and sample as context. For example, try “Rename the output field depot to hub. Keep uppercase conversion and tracking exactly as they are.” Review all steps after a free-form rewrite. Use synthetic data only.

Qwen checks the path reached by its sample using simulated services and can retry an invalid plan once within the time budget. This check cannot verify every branch, real delivery or whether the result captures every detail of your request. Preview changes do not publish the workflow.

## Run

Qwen receives a short routing example only when recognized actions match a supported connected pattern. Data prompts can use literal splitting, joining and replacement, item counting, decimal rounding and UTF-8 Base64 encoding. For example, ask “Manual trigger. Split trigger.text at each comma into items, then count the resulting items. Return just the count.” Test with `{"text":"red,green,blue"}` as the trigger payload. The expected output is `{"count":3}`.

From PowerShell in the repository root run `./scripts/start-local-ai.ps1`. The first run downloads the model anonymously, checks its SHA-256 digest, builds the application and starts the isolated forgecheck demo stack. Model weights stay outside the images. Ordinary Compose startup is unchanged. After setup, `./scripts/start-local-ai.ps1 -Offline` uses existing images and weights. Use the regular script again when source changes require rebuilding.

Open [the local studio](http://127.0.0.1:18098/). Generate checks the authenticated `GET /api/v1/ai/local` endpoint. When available Qwen is the initial UI choice. Without a healthy server the local pattern option remains usable. After submitting to Qwen, a failed request never switches to a different provider. For a stopped demo keep the volumes and stop its services with

```powershell
docker compose -p forgecheck -f docker-compose.yml -f infrastructure/isolated.yml -f infrastructure/local-ai.yml stop
```

## How it works

An authenticated client posts a prompt and `"provider":"qwen"` to `/api/v1/ai/generate`. Omitting provider keeps the previous API behavior. The local branch rejects credentials and skips the template index. It sends the fixed planning instructions and the prompt to a fixed private service. Only the APIs and model share the internal inference network. The model has a read-only weights mount and no host port. No provider credentials, stored workflows or execution history are sent. Do not include secrets in prompts.

The planner produces a short JSON plan with sample input. Java builds the graph, checks allowed node types and configuration keys, validates dependencies and routes, and returns an inactive preview. Generated sample data travels with navigation into the editor and is separate from live execution input. Reopening the saved workflow from the list uses the ordinary editor defaults. Review destinations, credentials, schedule and edge conditions before publishing.

One trigger and up to eleven actions are supported. Options include manual, webhook or scheduled triggers, JSON and text transformations, date formatting, array filters, deduplication, comparisons, delays, logs, notifications and explicitly requested HTTPS GET calls. Model inference is local for draft generation only. Connectors may require their own credentials and network access for real delivery. The isolated lab uses mocks. The model cannot create new connector implementations. Its interpretation can be incomplete or incorrect, including for valid JSON. Try a narrower prompt or adjust the graph manually.

## Verify

With the model running, execute the following in PowerShell. These checks create generated demo accounts and run simulations.

```powershell
$env:FORGE_TEST_LAB='1'
$env:FORGE_LOCAL_AI_TEST='1'
node tests/local-ai.mjs
Set-Location frontend
npm.cmd run e2e -- --workers=1 --grep-invert "Local Qwen"
Start-Sleep -Seconds 24
npm.cmd run e2e -- qwen.spec.ts
```

The separate browser invocations give the demo login limiter time to refill between batches. The live-model browser check exercises the selected model, generated sample and a new input with a known expected transformation.
