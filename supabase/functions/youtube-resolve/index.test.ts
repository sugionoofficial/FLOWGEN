// Offline fixture tests for the youtube-resolve edge function (helpers + handler).
// NOT a claim that the live YouTube InnerTube API works.
import { test } from "node:test";
import assert from "node:assert/strict";

let handler: (r: Request) => Promise<Response>;
(globalThis as any).Deno = {
  env: {
    get: (k: string) =>
      k === "SUPABASE_URL" ? "https://database.test" :
      k === "SUPABASE_PUBLISHABLE_KEYS" ? '{"default":"anon-key"}' : undefined,
  },
  serve: (h: typeof handler) => { handler = h; },
};

const { extractVideoId, pickMediaFormats } = await import("./index.ts");

const request = (body: unknown, auth = true) => new Request("https://function.test", {
  method: "POST",
  headers: { "content-type": "application/json", ...(auth ? { authorization: "Bearer test-session" } : {}) },
  body: JSON.stringify(body),
});

function mockFetch(innerTube: () => Response, authOk = true) {
  globalThis.fetch = (async (input: any) => {
    const url = String(input);
    if (url.includes("/auth/v1/user")) return authOk ? Response.json({ id: "user-1" }) : new Response("{}", { status: 401 });
    return innerTube();
  }) as typeof fetch;
}

test("extractVideoId handles watch, shorts, youtu.be, embed and raw ids", () => {
  assert.equal(extractVideoId("https://www.youtube.com/watch?v=DMeIqNq9wvw"), "DMeIqNq9wvw");
  assert.equal(extractVideoId("https://youtube.com/shorts/DMeIqNq9wvw?si=abc"), "DMeIqNq9wvw");
  assert.equal(extractVideoId("https://youtu.be/DMeIqNq9wvw?t=15"), "DMeIqNq9wvw");
  assert.equal(extractVideoId("https://www.youtube.com/embed/DMeIqNq9wvw"), "DMeIqNq9wvw");
  assert.equal(extractVideoId("https://www.youtube.com/live/DMeIqNq9wvw"), "DMeIqNq9wvw");
  assert.equal(extractVideoId("DMeIqNq9wvw"), "DMeIqNq9wvw");
  assert.equal(extractVideoId("https://example.com/video.mp4"), null);
  assert.equal(extractVideoId(""), null);
});

const muxed720 = {
  url: "https://rr3---sn.googlevideo.com/videoplayback?id=720",
  mimeType: 'video/mp4; codecs="avc1.64001F, mp4a.40.2"',
  height: 720, width: 1280, fps: 30, qualityLabel: "720p",
};
const muxed360 = {
  url: "https://rr3---sn.googlevideo.com/videoplayback?id=360",
  mimeType: 'video/mp4; codecs="avc1.42001E, mp4a.40.2"',
  height: 360, width: 640, fps: 30, qualityLabel: "360p",
};
const adaptive1080 = {
  url: "https://rr3---sn.googlevideo.com/videoplayback?id=1080v",
  mimeType: 'video/mp4; codecs="av01.0.08M.08"',
  height: 1080, width: 1920, fps: 30, qualityLabel: "1080p",
};
const audioOnly = {
  url: "https://rr3---sn.googlevideo.com/videoplayback?id=audio",
  mimeType: 'audio/mp4; codecs="mp4a.40.2"',
  audioQuality: "AUDIO_QUALITY_MEDIUM",
};
const ciphered = { signatureCipher: "s=ABC&sp=sig&url=https%3A%2F%2Fignored", height: 2160 };

test("pickMediaFormats prefers direct URLs and marks muxed audio correctly", () => {
  const formats = pickMediaFormats({
    streamingData: { formats: [muxed360, muxed720, ciphered], adaptiveFormats: [adaptive1080, audioOnly] },
  });
  assert.equal(formats.length, 4);
  const muxed = formats.filter((f) => f.has_audio && f.has_video).map((f) => f.height).sort((a, b) => b - a);
  assert.deepEqual(muxed, [720, 360]);
  const videoOnly = formats.find((f) => f.height === 1080);
  assert.equal(videoOnly.has_audio, false);
  assert.equal(videoOnly.has_video, true);
  const audio = formats.find((f) => f.mime.startsWith("audio/"));
  assert.equal(audio.has_video, false);
  assert.equal(audio.has_audio, true);
  // Format ber-signature-cipher (tanpa url) tidak pernah muncul.
  assert.ok(formats.every((f) => /^https?:/.test(f.url)));
});

test("pickMediaFormats tolerates empty or malformed payloads", () => {
  assert.deepEqual(pickMediaFormats(null), []);
  assert.deepEqual(pickMediaFormats({}), []);
  assert.deepEqual(pickMediaFormats({ streamingData: { formats: "nope" } }), []);
  const dedup = pickMediaFormats({ streamingData: { formats: [muxed720, muxed720] } });
  assert.equal(dedup.length, 1);
});

test("handler returns direct media urls for a public video", async () => {
  mockFetch(() => Response.json({
    playabilityStatus: { status: "OK" },
    videoDetails: { title: "Fixture Video", lengthSeconds: "213" },
    streamingData: { formats: [muxed360, muxed720], adaptiveFormats: [adaptive1080] },
  }));
  const res = await handler(request({ url: "https://youtu.be/DMeIqNq9wvw" }));
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.video_id, "DMeIqNq9wvw");
  assert.equal(body.title, "Fixture Video");
  const best = body.formats.find((f: any) => f.has_audio && f.has_video && f.height === 720);
  assert.ok(best.url.startsWith("https://rr3---sn.googlevideo.com/"));
});

test("handler surfaces playability errors and rejects unauthenticated calls", async () => {
  mockFetch(() => Response.json({ playabilityStatus: { status: "LOGIN_REQUIRED", reason: "Video pribadi" } }));
  let res = await handler(request({ url: "https://www.youtube.com/watch?v=DMeIqNq9wvw" }));
  assert.equal(res.status, 422);
  assert.match((await res.json()).error, /Video pribadi/);

  mockFetch(() => Response.json({}), false);
  res = await handler(request({ url: "https://www.youtube.com/watch?v=DMeIqNq9wvw" }));
  assert.equal(res.status, 401);

  mockFetch(() => Response.json({}), true);
  res = await handler(request({ url: "https://example.com/nope" }));
  assert.equal(res.status, 400);
});
