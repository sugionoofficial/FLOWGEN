import { test } from "node:test";
import assert from "node:assert/strict";
import { fitParams, fitVideoDuration, generationParams, MaxAdzParameterError } from "./maxadz-params.ts";

const rangeModel = (id: string, min: number, max: number, extra = {}) => ({
  modelId: id, modelName: "test model", maxRefImages: 5,
  schemes: [{ durationRange: { min, max }, constraints: { ratio: ["16:9", "9:16"], resolution: ["720p", "360p", "1080p", "4k"] },
    skus: [{ min_duration: min, max_duration: max }] }], ...extra,
});
const optionsFor = (model: object) => ({ videoModels: [model] });

// These contain only public model IDs/limits observed from /creation/options.
const observedModels = [
  ["9004", 3, 15, 3], ["53", 3, 15, 3], ["41", 3, 10, 3], ["30", 10, 10, 10],
  ["5", 4, 15, 4], ["44", 4, 15, 4], ["25", 4, 30, 4],
] as const;

test("regression: Ultra 10 seconds must not snap to the 15-second endpoint", () => {
  const oldEndpoints = [3, 15];
  assert.equal(oldEndpoints.reduce((best, d) => Math.abs(d - 10) < Math.abs(best - 10) ? d : best), 15);
  const options = optionsFor(rangeModel("9004", 3, 15));
  for (const resolution of ["720p", "360p", "1080p", "4k"]) {
    const result = fitParams(options, "9004", true, { duration: 10, ratio: "9:16", resolution });
    assert.equal(result.duration, 10);
    assert.equal(result.resolution, resolution);
    assert.deepEqual(result.notes, []);
  }
});

for (const [id, min, max, expectedMin] of observedModels) {
  test(`every legal duration is preserved for model ${id}`, () => {
    const options = optionsFor(rangeModel(id, min, max));
    for (let d = expectedMin; d <= 10; d++) assert.equal(fitVideoDuration(options, id, d), d);
    for (const d of [11, 15, 30, 120, 999, Infinity, NaN, undefined]) assert.equal(fitVideoDuration(options, id, d), 10);
    assert.equal(fitVideoDuration(options, id, 1), expectedMin);
  });
}

test("manual policies also apply when creation/options is unavailable", () => {
  for (const [id, , , min] of observedModels) {
    assert.equal(fitVideoDuration({}, id, 30), 10);
    assert.equal(fitVideoDuration({}, id), 10);
    assert.equal(fitVideoDuration({}, id, 1), min);
  }
  assert.equal(fitVideoDuration({}, "unknown", 30), 10);
  assert.equal(fitVideoDuration({}, "unknown", 9.7), 10);
  assert.equal(fitVideoDuration({}, "unknown", 0), 10);
  assert.equal(fitVideoDuration({}, "unknown", -1), 10);
});

test("continuous durationRange for a future model retains intermediate values", () => {
  const options = optionsFor(rangeModel("future", 3, 15));
  for (let d = 3; d <= 10; d++) assert.equal(fitVideoDuration(options, "future", d), d);
  assert.equal(fitVideoDuration(options, "future", 15), 10);
});

test("SKU ranges support both snake_case and camelCase", () => {
  for (const sku of [{ min_duration: 4, max_duration: 30 }, { minDuration: 4, maxDuration: 30 }]) {
    const options = optionsFor({ modelId: "future", schemes: [{ skus: [sku] }] });
    for (let d = 4; d <= 10; d++) assert.equal(fitVideoDuration(options, "future", d), d);
  }
});

test("discrete lists do not accidentally become continuous ranges", () => {
  for (const key of ["values", "options"]) {
    const options = optionsFor({ modelId: "future", schemes: [{ durationRange: { min: 5, max: 10, [key]: [5, 10, 15] } }] });
    assert.equal(fitVideoDuration(options, "future", 6), 5);
    assert.equal(fitVideoDuration(options, "future", 10), 10);
    assert.equal(fitVideoDuration(options, "future", 15), 10);
  }
});

test("gaps between separate ranges are not accepted", () => {
  const options = optionsFor({ modelId: "future", schemes: [
    { durationRange: { min: 3, max: 4 } }, { durationRange: { min: 8, max: 10 } },
  ] });
  assert.equal(fitVideoDuration(options, "future", 6), 4);
  assert.equal(fitVideoDuration(options, "future", 9), 9);
});

test("models with no non-VIP duration fail closed", () => {
  assert.throws(() => fitVideoDuration(optionsFor(rangeModel("future", 11, 30)), "future", 10), MaxAdzParameterError);
  assert.throws(() => generationParams(optionsFor(rangeModel("future", 11, 30)), { model_id: "future", duration: 10 }), { status: 400 });
});

test("unknown IDs do not inherit constraints from the first model", () => {
  const options = optionsFor(rangeModel("30", 10, 10));
  assert.equal(fitVideoDuration(options, "future", 7), 7);
  assert.equal(fitVideoDuration(options, "", 7), 10);
});

test("name policy fallback is exact and handles whitespace/case", () => {
  const options = optionsFor(rangeModel("region-id", 3, 30, { modelName: "  MaxFlash   FAST " }));
  assert.equal(fitVideoDuration(options, "region-id", 5), 10);
  const other = optionsFor(rangeModel("region-id", 3, 30, { modelName: "Not MaxFlash fast" }));
  assert.equal(fitVideoDuration(other, "region-id", 5), 5);
});

test("image payloads omit video duration and resolution", () => {
  const options = { imageModels: [{ modelId: "9005", maxRefImages: 5, schemes: [
    { constraints: { size: ["9:16"], quality: ["2K", "4K"] } },
  ] }] };
  const { payload } = generationParams(options, { mode: 1, model_id: "9005", duration: 30, resolution: "720p", ratio: "9:16", quality: "4K" });
  assert.deepEqual(payload, { mode: 1, modelId: "9005", ratio: "9:16", quality: "4K" });
});

test("video estimate/submit share identical normalized generation parameters", () => {
  const options = optionsFor(rangeModel("9004", 3, 15));
  const params = { model_id: "9004", duration: 10, ratio: "9:16", resolution: "720p" };
  assert.deepEqual(generationParams(options, { action: "estimate", ...params }),
    generationParams(options, { action: "submit", prompt: "local test", template_id: "template-test", ...params }));
});
