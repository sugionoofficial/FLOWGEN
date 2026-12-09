// Shared by the deployed maxadz-gen function and the archived monolith.
// FLOWGEN subscription tiers select models; they do NOT upgrade the provider
// account to MaxAdz VIP. Keep that account's ten-second limit server-side too.
export const MAXADZ_MAX_DURATION = 10;

type Json = Record<string, unknown>;
export type ParamInput = { ratio?: string; resolution?: string; quality?: string; duration?: number };
export type FittedParams = ParamInput & { maxRefImages: number; notes: string[] };

export class MaxAdzParameterError extends Error {
  status = 400;
}

const object = (value: unknown): Json | null =>
  value !== null && typeof value === "object" && !Array.isArray(value) ? value as Json : null;
const objects = (value: unknown): Json[] =>
  Array.isArray(value) ? value.map(object).filter((v): v is Json => v !== null) : [];
const normalizedName = (value: unknown) => String(value ?? "").trim().toLowerCase().replace(/\s+/g, " ");

function modelOf(options: Json, modelId: string, video: boolean): Json | null {
  const models = objects(video ? options.videoModels : options.imageModels);
  // An unknown explicit ID must not inherit the first model's constraints.
  return (modelId ? models.find((m) => String(m.modelId ?? "") === modelId) : models[0]) ?? null;
}

/** Manual duration policies match the Android picker; IDs are provider IDs. */
function policyMinimum(modelId: string, name: unknown): number | null {
  if (modelId === "30") return 10;
  if (["9004", "53", "41"].includes(modelId)) return 3;
  if (["5", "44", "25"].includes(modelId)) return 4;
  const n = normalizedName(name);
  if (n === "maxflash fast") return 10;
  if (["maxflash ultra", "maxflash vip 2.0", "maxflash vip"].includes(n)) return 3;
  if (["seedance-2.0", "seedance-933-fast", "seedance-2.5", "seedance 2.0", "seedance 2.0 fast", "seedance 2.5"].includes(n)) return 4;
  return null;
}

const seconds = (v: unknown): number | null => {
  const n = Number(v);
  return Number.isInteger(n) && n >= 1 && n <= 120 ? n : null;
};

/**
 * Expand RANGES, not just their endpoints. Previously [3,15] was treated as
 * two discrete choices, so the nearest endpoint to an input of 10 was 15!
 * Explicit lists and gaps between separate ranges remain discrete.
 */
function durationChoices(model: Json | null): number[] {
  const values = new Set<number>();
  const add = (v: unknown) => { const n = seconds(v); if (n !== null) values.add(n); };
  const range = (lo: unknown, hi: unknown): boolean => {
    const min = seconds(lo), max = seconds(hi);
    if (min === null || max === null || min > max) return false;
    for (let n = min; n <= max; n++) values.add(n);
    return true;
  };
  for (const scheme of objects(model?.schemes)) {
    const dr = object(scheme.durationRange);
    if (dr) {
      const explicit = [dr.values, dr.options].flatMap((v) => Array.isArray(v) ? v : [])
        .map(seconds).filter((v): v is number => v !== null);
      if (explicit.length) {
        explicit.forEach(add);
        continue;
      }
      if (range(dr.min, dr.max)) continue;
    }
    for (const sku of objects(scheme.skus)) {
      const lo = sku.min_duration ?? sku.minDuration;
      const hi = sku.max_duration ?? sku.maxDuration;
      if (!range(lo, hi)) {
        add(sku.duration);
        add(lo);
        add(hi);
      }
    }
  }
  return [...values].sort((a, b) => a - b);
}

export function fitVideoDuration(options: Json, modelId: string, input?: number): number {
  const model = modelOf(options, modelId, true);
  const minimum = policyMinimum(modelId || String(model?.modelId ?? ""), model?.modelName);
  const want = Number.isFinite(input) && Number(input) > 0
    ? Math.round(Number(input)) : MAXADZ_MAX_DURATION;
  if (minimum !== null) return Math.max(minimum, Math.min(MAXADZ_MAX_DURATION, want));

  const all = durationChoices(model);
  const allowed = all.filter((n) => n <= MAXADZ_MAX_DURATION);
  if (all.length && !allowed.length) {
    throw new MaxAdzParameterError("Model ini tidak mendukung durasi hingga 10 detik untuk akun penyedia MaxAdz.");
  }
  if (!allowed.length) return Math.max(1, Math.min(MAXADZ_MAX_DURATION, want));
  // Exact/interior values are retained; ties between discrete choices use the
  // shorter duration. The candidate set can NEVER include a value above 10.
  return allowed.reduce((best, n) => Math.abs(n - want) < Math.abs(best - want) ? n : best, allowed[0]);
}

/** Preserve the existing ratio/resolution/quality/ref-count contract. */
export function fitParams(options: Json, modelId: string, video: boolean, input: ParamInput): FittedParams {
  const model = modelOf(options, modelId, video);
  const ratios: string[] = [], resolutions: string[] = [], qualities: string[] = [];
  const readSchemes = (schemes: unknown) => {
    for (const scheme of objects(schemes)) {
      const c = object(scheme.constraints) ?? {};
      const arr = (key: string): string[] => Array.isArray(c[key])
        ? (c[key] as unknown[]).map(String).filter((v) => v.trim() !== "") : [];
      if (video) {
        ratios.push(...arr("ratio"));
        resolutions.push(...arr("resolution").map((v) => v.toLowerCase()));
      } else {
        ratios.push(...(arr("size").length ? arr("size") : arr("ratio")));
        qualities.push(...arr("quality"));
      }
    }
  };
  readSchemes(model?.schemes);
  if (!video) for (const schemes of Object.values(object(model?.schemesByMode) ?? {})) readSchemes(schemes);
  const notes: string[] = [];
  const pick = (value: string | undefined, allowed: string[], label: string): string | undefined => {
    const v = (value ?? "").trim();
    if (!allowed.length) return v || undefined;
    const exact = allowed.find((a) => a.toLowerCase() === v.toLowerCase());
    if (v && exact) return exact;
    if (v) notes.push(`${label} "${v}" tidak tersedia untuk model ini → dipakai ${allowed[0]}`);
    return allowed[0];
  };
  const duration = video ? fitVideoDuration(options, modelId, input.duration) : undefined;
  if (video && Number.isFinite(input.duration) && duration !== input.duration) {
    notes.push(`durasi ${input.duration} dtk disesuaikan menjadi ${duration} dtk`);
  }
  const cap = Number(model?.maxRefImages);
  return {
    ratio: pick(input.ratio, ratios, "rasio"),
    resolution: video ? pick(input.resolution, resolutions, "resolusi") : undefined,
    quality: video ? undefined : pick(input.quality, qualities, "kualitas"),
    duration,
    maxRefImages: Number.isFinite(cap) && cap >= 1 && cap <= 10 ? cap : 10,
    notes,
  };
}

/** One payload builder for estimate AND submit, including the options-failure path. */
export function generationParams(options: Json, body: Json): { payload: Json; fitted: FittedParams } {
  const mode = Number(body.mode ?? 2), video = mode !== 1;
  const modelId = body.model_id ? String(body.model_id) : "";
  const fitted = fitParams(options, modelId, video, {
    ratio: body.ratio ? String(body.ratio) : undefined,
    resolution: body.resolution ? String(body.resolution) : undefined,
    quality: body.quality ? String(body.quality) : undefined,
    duration: body.duration != null ? Number(body.duration) : undefined,
  });
  const payload: Json = { mode };
  if (modelId) payload.modelId = modelId;
  if (fitted.ratio) payload.ratio = fitted.ratio;
  if (video) {
    if (fitted.resolution) payload.resolution = fitted.resolution;
    payload.duration = fitted.duration;
  } else if (fitted.quality) payload.quality = fitted.quality;
  return { payload, fitted };
}
