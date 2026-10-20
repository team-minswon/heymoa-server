import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import path from "node:path";

const [serverRoot, webRoot] = process.argv.slice(2);
const webRequire = createRequire(path.join(webRoot, "package.json"));
const vitestRequire = createRequire(webRequire.resolve("vitest/package.json"));
const { createServer } = await import(vitestRequire.resolve("vite"));
const vite = await createServer({ root: webRoot, configFile: false, resolve: { alias: { "@": webRoot } }, server: { middlewareMode: true, hmr: false }, appType: "custom" });
try {
  const { topicDigests } = await vite.ssrLoadModule("/lib/notes/review/topics.ts");
  const { buildReviewGraph } = await vite.ssrLoadModule("/lib/notes/review/graph-model.ts");
  const { topicsToMarkdown } = await vite.ssrLoadModule("/lib/notes/review/markdown.ts");
  const { data } = JSON.parse(readFileSync(path.join(serverRoot, "build/pair/legacy-summary.json"), "utf8"));
  const before = structuredClone(data);
  delete before.topics;
  for (const agenda of before.agendas) { delete agenda.memberships; agenda.description = []; }
  const digests = topicDigests(data, new Map(), () => null);
  assert.deepEqual(digests.map(x => x.text), topicDigests(before, new Map(), () => null).map(x => x.text));
  assert.ok(topicsToMarkdown(digests).includes("옛 설명 첫 줄 둘째 줄"));
  assert.deepEqual(buildReviewGraph(data, []), buildReviewGraph(before, []));
  const omitted = structuredClone(data);
  for (const agenda of omitted.agendas) for (const field of ["sentences", "agendaItemId", "centerItemId", "alsoItemIds"]) delete agenda[field];
  const omissionReady = topicDigests(omitted, new Map(), () => null)[0].text.includes("옛 설명 첫 줄");
  const result = { consumer: webRoot, producer: "real test-server HTTP response", compatibility: "PASS", copy_content: "PASS", legacy_fields_omitted: omissionReady ? "PASS" : "NOT_READY", graph_scope: "empty-members HTTP fixture only; cross-topic roles covered by core tests", scope: "actual consumer functions; no browser or PDF rendering" };
  writeFileSync(path.join(serverRoot, "build/pair/web-pair.json"), JSON.stringify(result, null, 2));
  console.log(JSON.stringify(result));
} finally { await vite.close(); }
