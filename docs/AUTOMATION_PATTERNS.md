# Automation patterns

The pattern-assisted provider remains available alongside the optional [Qwen local model](LOCAL_AI.md). Qwen can use a matching connected graph as an optional routing example. It receives only supported action types and numerical links. A match is optional and the model runs locally.

## Converting a pattern

Choose **Templates → Search full library**. Expand a result and preview it without calling a model. Choose **Use draft** to save a copy and **Test** to simulate. The authenticated endpoint `GET /api/v1/patterns/{id}/preview` resolves IDs in the current packaged catalog. Save the draft before changing index revisions.

| Search mode | Coverage | Behavior |
| --- | ---: | --- |
| CONNECTED | 46 | Preserve the recorded main edges and IF ports using native nodes and sample configurations. |
| PARTIAL | 48,741 | Show one result per combination of compatible actions among matches. The preview distinguishes retained paths, suggested links and local adaptations. |
| REFERENCE | 76,205 | Inspect available steps. No direct conversion. |

The original 17,257 groups contribute 46 connected drafts and 8,850 partial matches. The remaining 8,361 lack a usable mapping. Connector aliases can change behavior. For example, a Gmail step becomes a sample SMTP send and an HTTP step becomes a local mock GET. Test uses simulated services. Configure real inputs and verify every external action before publishing. A partial workflow keeps the path reachable from a single supported trigger until a dependency is missing. Where no useful path can be retained, a partial starter uses manual input and proposes compatible data connections in action order. For example, a text splitter produces items for a counter. Unrelated actions stay separate. This fallback omits original approvals and rules. The connected mode preserves links only, since the index omits parameter values and trigger settings.

## Local adaptations

Search for `WorkflowBench choosefromlist count` and select **Distinct partial starters → Preview local adaptation**. Save with **Use draft**, open **Test**, and use this sample.

```json
{"trigger":{"items":["bus","train","flight","ferry"],"index":2},"mocks":{}}
```

The selection and count run in parallel. **Collect results** returns `{"selected":"flight","count":4}`. A negative, fractional or out-of-range index fails validation. The list is supplied by the user. No remote list is accessed.

For the 45,502 previously unlinked rows, Flow Forge compiles the supported actions into 973 distinct graph structures. It can prepare messages, select a list item by zero-based index, extract a mock API response, feed compatible fields into other steps and merge branch outputs into a named JSON result. The diagrams describe the adaptation. They cannot recover missing source parameters, authorizations or business rules. Older saved workflows are unchanged.

Of these rows, 24,974 use only local operations and 20,528 include an external connector. HTTP reads default to the demo endpoint. External services use mock responses during simulation. In these adaptations email and chat actions use a separate message field and require explicit confirmation. Live run input defaults to unconfirmed. Check recipients, allowed hosts, permissions and approval conditions before publishing.

The catalog test executes the native registry and decision logic on each adaptation with synthetic values. Run `node tests/catalog.mjs` with `FORGE_TEST_LAB=1` against the isolated stack for the connected simulations and two live local list runs.

## Additional action index

The [WorkflowBench archive](https://huggingface.co/datasets/openbmb/WorkflowLLM/tree/d0de182c3f9abac5c4ded9ae2eadcd8155ee1435) contains 110,333 JSON entries across seed and synthesized files. This is a raw file count, distinct from the authors' reported training set size. Of these, 421 lacked usable action lists or fell outside the bounds. The other 109,912 yielded 107,735 groups by coarse topic and ordered API names. Topic selection uses a fixed vocabulary. These action lists have no verified edges. No source code, pickle objects, original queries or example data are executed or shipped.

To rebuild on Windows with tar.exe or Unix with unzip, download the pinned data.zip into .local and run the extractor. It verifies the archive digest and counts. The raw archive is unnecessary at runtime.

```powershell
curl.exe -fL https://huggingface.co/datasets/openbmb/WorkflowLLM/resolve/d0de182c3f9abac5c4ded9ae2eadcd8155ee1435/data.zip -o .local/workbench.zip
node scripts/index-workflowbench.mjs
```

## Source and transformations

The [Ker102 n8n Mega Workflows dataset](https://huggingface.co/datasets/Ker102/n8n-mega-workflows/tree/22d92571f7c678fcbc7b8c0b5c182018ad5b4099) declares [Apache 2.0](../backend/src/main/resources/automation-LICENSE.txt). See the [modification notice](../backend/src/main/resources/automation-NOTICE.txt).

The pinned download contained 131,648 rows, including 97,000 marked generated. The offline extractor read every row and skipped zero. It removes sticky notes, retains normalized node types and converts main connections to zero-based source, output port and target indices. It groups matching category, ordered type list and sorted connection set. This yielded 17,257 structures in 26 categories. The same graph saved in a different node order can appear more than once. Settings, trigger schedules and field mappings are deliberately ignored. 3,704 groups have no main links. Some include cycles or disconnected steps. The index is useful for discovery and should not be treated as a count of tested workflows.

The 203,208-byte packaged index contains no original node names, source instructions, parameters, endpoint settings, scripts or credential values. Nothing imported is executed. The normal application build uses this checked-in index without downloading the source.

## Regeneration

From the repository root with Node 24 and PowerShell, allow about 1.6 GB of temporary storage. The script checks the source digest, row count and group count before writing.

```powershell
New-Item -ItemType Directory -Force .local
curl.exe -fsSL "https://huggingface.co/datasets/Ker102/n8n-mega-workflows/resolve/22d92571f7c678fcbc7b8c0b5c182018ad5b4099/train.jsonl?download=true" -o .local/automation.jsonl
node scripts/index-patterns.mjs
```

## Search and generation

The authenticated `GET /api/v1/patterns?q=manual%20api%20slack&page=0&mode=CONNECTED` returns up to six results per page. The default mode ALL includes both sources. Search uses normalized substring matches against categories and component names, with common query aliases. Each source is ordered by frequency within its own index. Frequency does not measure correctness.

**Use supported steps** extracts an editable starting prompt for a subset of operations, using sample settings. It omits unsupported apps, conditions, repeated steps and original branch semantics. **Adapt prompt** copies a bounded description for rewriting or a configured provider. Neither action runs a workflow.

`POST /api/v1/ai/generate` takes a prompt and optional credential ID. Related structures are selected by term overlap. Up to 20 high-scoring references contribute frequency-weighted follow-up suggestions from matching outgoing edges. The provider prompt can include up to three acyclic examples expressed as fixed vocabulary and integer links. No original prompt text from the dataset enters that context. A selected provider receives the user's prompt. Keep secrets out of it.

Local generation uses supported English clauses and existing curated patterns. Examples include “Every weekday at 4:30 pm fetch API data then wait 2 minutes then email” and “Webhook, if amount exceeds 100 then Slack and Discord otherwise log”. It supports a single simple comparison with an optional alternative. Times default to UTC. Review field types, trigger, timing, branch labels, channel destinations and the sample payload. Unrecognized instructions may be missed or rejected. Complex user requests require manual editing or a configured provider. There is no training step or guaranteed general-purpose language understanding.

Generated graphs pass the standard safety and planning checks. Inspect the preview, save an inactive draft, and simulate before publishing. Publishing still requires allowed destinations and any necessary credentials. Local test notifications use simulated outputs. The local Qwen model was exercised with synthetic data. External model providers were not tested.
