// Clip Otomatis AI v2 — discovery klip viral berbasis transkrip ucapan.
//
// Mesin skor viralitas diport dari OpenClip Studio `viralityService.js`
// (MIT License, Copyright (c) 2026 paragbml) dan diadaptasi untuk FLOWGEN:
// satuan milidetik, bank kata/regex dwibahasa (Indonesia + Inggris), tanpa
// panggilan LLM (deterministik, tanpa API key), plus rencana jump-cut dan
// cue caption kinetik dari kata per kata.
//
// Body: { duration_ms, words[{start_ms,end_ms,word}], language?, target_platform?, max_clips? }
// Balasan: { ok, engine, summary, language, words, subtitles, hooks, clips, jump_cut }
//
// Semua hasil dijepit ke durasi video; video tanpa ucapan mengembalikan
// no_speech=true dan saran kosong (tidak ada teks yang dibuat-buat).

import { assertAccountActive } from "../_shared/account-status.ts";

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const corsHeaders: Record<string, string> = {
  "X-Flowgen-Clip-Revision": "clip-transcript-v1",
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

export async function requireUser(req: Request): Promise<{ id: string } | Response> {
  const auth = req.headers.get("authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return json({ error: "Login diperlukan." }, 401);
  const res = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
    headers: { apikey: anonKey || serviceKey, Authorization: auth },
  });
  if (!res.ok) return json({ error: "Sesi login tidak valid." }, 401);
  const user = await res.json().catch(() => null);
  if (!user?.id) return json({ error: "Sesi login tidak valid." }, 401);
  return { id: String(user.id) };
}

// ---- Tipe data ---------------------------------------------------------------

export interface ClipWord {
  start_ms: number;
  end_ms: number;
  word: string;
}

export interface ClipSentence {
  start_ms: number;
  end_ms: number;
  text: string;
  words: ClipWord[];
  endsInTerminalPunctuation: boolean;
  lastWordClean: string;
}

export interface ClipRange {
  start_ms: number;
  end_ms: number;
}

export interface ClipCandidate extends ClipRange {
  title: string;
  caption: string;
  hashtags: string[];
  score: number;
  hook_type: string;
  why: string;
  snippet: string;
}

export interface HookResult extends ClipRange {
  title: string;
  why: string;
  score: number;
}

export interface DiscoverResult {
  summary: string;
  language: string;
  hooks: HookResult[];
  clips: ClipCandidate[];
  subtitles: Array<ClipRange & { text: string }>;
  jump_cut: { removed: ClipRange[]; kept: ClipRange[] };
}

// ---- Konstanta & bank kata dwibahasa -----------------------------------------

const MIN_HOOK_MS = 10_000;
const MAX_HOOK_MS = 30_000;
const MIN_CLIP_MS = 5_000;
const MAX_CLIP_MS = 60_000;
const MAX_SUBTITLE_LINES = 200;
const MAX_WORDS = 40_000;

const STOPWORDS = new Set([
  // English
  "the", "and", "that", "this", "with", "from", "have", "were", "they", "what",
  "your", "about", "there", "their", "which", "would", "could", "should", "been",
  "will", "when", "them", "some", "than", "into", "just", "more", "also", "very",
  "most", "only", "even", "then", "here", "like", "these", "where", "after", "first",
  // Indonesia
  "yang", "untuk", "dengan", "adalah", "atau", "karena", "akan", "bisa", "tidak",
  "itu", "ini", "saja", "juga", "sudah", "belum", "masih", "lebih", "paling", "para",
]);

const DANGLING_WORDS = new Set([
  // English
  "a", "an", "the", "and", "but", "or", "so", "because", "like", "if",
  "that", "which", "with", "to", "when", "as", "then", "than", "of", "in",
  "on", "at", "by", "for", "about", "is", "are", "was", "were", "my", "your",
  "their", "his", "her", "our", "its", "into", "from", "up", "down", "out",
  "over", "under", "just", "very", "really", "also", "even", "who", "whom",
  "whose", "where", "why", "how", "what", "be", "been", "being", "have", "has", "had",
  // Indonesia
  "yang", "dan", "atau", "tapi", "tetapi", "karena", "kalau", "jika", "agar",
  "supaya", "untuk", "dengan", "di", "ke", "dari", "itu", "ini", "pada", "oleh",
  "sebagai", "dalam", "akan", "sudah", "telah", "sedang", "lagi", "juga", "saja",
  "pun", "lah", "kah", "nya", "saya", "aku", "kamu", "kau", "lu", "lo", "dia",
  "kami", "kita", "mereka", "ini", "adalah", "bisa", "dapat", "harus", "mau", "ingin",
]);

const BANTER_PHRASES = [
  // English
  "stream check", "hair check", "mic check", "carry back", "carry backpack",
  "finish up your copy", "is it alive", "can you hear me", "check check",
  "keep it on me", "testing mic", "one two three", "just making sure",
  "is it on", "hold on let me", "turn around", "adjust the camera",
  "can you hold this", "where are we going", "let me grab", "check check check",
  "test test", "sound check", "is the stream working", "wait hold on",
  "chat is this real", "stream setup", "can you hear",
  // Indonesia
  "cek mic", "tes mic", "tes satu dua", "cek sound", "bisa dengar",
  "tunggu bentar", "bentar ya", "aku matikan dulu", "kameranya", "lampunya",
  "streamingnya", "masih nyala", "sudah nyala", "coba cek", "halo tes",
];

const BROKEN_START_PATTERNS = new RegExp(
  "^(" +
    // English
    "why do i say this|notice i didn|these are the things|and then be able to|and that is why|so that is why|as i was saying|like i said|that is a great question|that's a great question|in fact this is a broader|of calls do this|well as weird as it may sound|not every single day|and so on and so forth|and then|and also|and that|and so|and but|but then|so then|or then|great so let|why did you start|before i answer i|and notice i'm saying|i thought it was all done|that's great,? so|this is what happened|now what happened was|is there a reason for that|well they're like|yeah just making sure|just keep it on me|gotta do a hair check|all right what's up|" +
    // Indonesia
    "jadi gini|jadi begini|ya jadi|intinya sih|yang saya mau bilang|yang tadi saya|seperti yang saya bilang|seperti saya bilang|pertanyaan yang bagus|oke pertanyaan bagus|jadi intinya|terus terus|dan terus|dan juga|dan itu|dan jadi|tapi terus|tapi jadi|nah terus|nah jadi|sudah dulu ya|tunggu dulu ya|mau tanya dulu|sebelum saya jawab" +
    ")\\b",
  "i",
);

const EMOTION_WORDS: Record<string, Set<string>> = {
  highStakes: new Set([
    "knife", "stab", "stabbed", "kill", "killed", "police", "court", "jail", "attack",
    "fought", "fight", "weapon", "murder", "died", "arrest", "threat", "danger", "gun",
    "blood", "survive", "dead",
    "pisau", "bunuh", "dibunuh", "polisi", "penjara", "pengadilan", "mati", "meninggal",
    "darah", "todong", "perampokan", "kejahatan", "kriminal", "ancaman", "bahaya",
    "berkelahi", "dipukul", "ditangkap", "kecelakaan", "selamat", "senjata",
  ]),
  surprise: new Set([
    "wow", "whoa", "omg", "insane", "crazy", "unbelievable", "incredible", "no way",
    "seriously", "shocking", "mind-blowing",
    "wow", "gila", "nggak", "nyangka", "kaget", "heran", "luar", "biasa", "serius",
    "tidak", "percaya", "ajaib", "diluar", "dugaan", "astaga", "yaampun",
  ]),
  humor: new Set([
    "funny", "hilarious", "lol", "laugh", "joke", "haha", "lmao", "comedy", "bro", "bruh",
    "lucu", "ketawa", "ngakak", "wkwk", "lelucon", "canda", "guyon", "receh", "komedi",
  ]),
  conflict: new Set([
    "wrong", "disagree", "argue", "fight", "versus", "debate", "however", "actually",
    "false", "lie", "liar", "foolish", "stupid", "nonsense", "mistake", "problem",
    "salah", "debat", "berantem", "cekcok", "lawan", "setuju", "hoax", "bohong",
    "fitnah", "bodoh", "omong", "kosong", "masalah", "konflik", "ribut",
  ]),
  empathy: new Set([
    "love", "heart", "feel", "cry", "emotional", "sad", "beautiful", "kind", "care",
    "peace", "forgive",
    "cinta", "sayang", "hati", "perasaan", "sedih", "nangis", "terharu", "ikhlas",
    "sabar", "baik", "indah", "maaf", "kasih", "tenang",
  ]),
  authority: new Set([
    "research", "study", "studies", "scientist", "professor", "expert", "data", "proven",
    "evidence", "fact", "facts", "statistics", "according",
    "riset", "penelitian", "ahli", "dokter", "profesor", "pakar", "data", "fakta",
    "bukti", "statistik", "menurut", "jurnal", "studi", "terbukti", "angka",
  ]),
  curiosity: new Set([
    "secret", "hidden", "nobody", "unknown", "mystery", "discover", "reveal", "truth",
    "untold", "expose", "behind",
    "rahasia", "tersembunyi", "misteri", "fakta", "bongkar", "terungkap", "sebenarnya",
    "dibalik", "jarang", "diketahui", "publik", "blak", "blakan",
  ]),
  urgency: new Set([
    "now", "today", "immediately", "stop", "must", "need", "urgent", "critical",
    "important", "warning", "danger", "quickly",
    "sekarang", "hari", "wajib", "harus", "stop", "penting", "darurat", "peringatan",
    "bahaya", "cepat", "segera", "jangan", "sampai", "terlambat",
  ]),
  positive: new Set([
    "great", "awesome", "amazing", "love", "win", "wonderful", "fantastic", "perfect",
    "brilliant", "excellent", "best",
    "bagus", "keren", "hebat", "mantap", "juara", "menang", "indah", "sempurna",
    "terbaik", "sukses", "keren", "asik", "seru",
  ]),
  negative: new Set([
    "bad", "hate", "boring", "terrible", "pain", "failure", "worst", "awful", "horrible",
    "jelek", "benci", "bosan", "gagal", "hancur", "terburuk", "sial", "pahit", "parah",
    "menyebalkan", "zonk", "rugi",
  ]),
};

interface HookPattern {
  regex: RegExp;
  type: string;
  boost: number;
}

const HOOK_PATTERNS: HookPattern[] = [
  // 0. High-stakes confession (EN + ID)
  {
    regex: /\b(almost (got )?(stopped|stabbed|killed|attacked|shot|died|arrested)|with (a|my) knife|had a knife|pulled (a|out a) (knife|gun)|wanted to kill|go to jail|go to court|case went to court|called the police|police came|found on camera|started fighting)\b/i,
    type: "Shocking Confession",
    boost: 48,
  },
  {
    regex: /\b(hampir (dibunuh|ditusuk|dipukul|ditangkap|mati|ketahuan)|ada pisau|bawa pisau|masuk penjara|ke polisi|lapor polisi|di kamera|berantem|dipukul|ke pengadilan|mau bunuh)\b/i,
    type: "Shocking Confession",
    boost: 48,
  },
  // 1. Actionable advice
  {
    regex: /\b(the best way to|the most important thing|the secret to|the single biggest|the number one|the key to|how to actually|how you can|here is how)\b/i,
    type: "Actionable Advice",
    boost: 35,
  },
  {
    regex: /\b(cara terbaik|hal terpenting|rahasia (untuk|besar)|kunci (utama|sukses)|nomor satu|ini caranya|gimana caranya|tipsnya|paling utama|cara paling)\b/i,
    type: "Actionable Advice",
    boost: 35,
  },
  // 2. Curiosity gap
  {
    regex: /\b(here's why|the reason why|nobody talks about|nobody knows|the truth about|the real reason|this is why|what happens when|you have to understand)\b/i,
    type: "Curiosity Gap",
    boost: 32,
  },
  {
    regex: /\b(ini (alasan|penyebab)nya|alasan (kenapa|mengapa)|tidak ada yang (bahas|bicara|tahu)|faktanya|yang sebenarnya|ternyata ini|apa yang terjadi|kamu harus tahu|jarang dibahas)\b/i,
    type: "Curiosity Gap",
    boost: 32,
  },
  // 3. Pattern interrupt
  {
    regex: /\b(stop doing|never do|biggest mistake|worst thing|you won't believe|you should never|don't ever|huge problem)\b/i,
    type: "Pattern Interrupt",
    boost: 30,
  },
  {
    regex: /\b(stop (lakukan|pakai|gunakan)|jangan (pernah|lagi|sampai)|kesalahan (terbesar|besar)|paling (parah|fatal)|kamu tidak akan percaya|masalah besar|jangan pernah)\b/i,
    type: "Pattern Interrupt",
    boost: 30,
  },
  // 4. Contrarian
  {
    regex: /\b(people don't realize|everyone thinks|what if i told you|what you have to realize|most people don't|most people have heard)\b/i,
    type: "Contrarian Take",
    boost: 28,
  },
  {
    regex: /\b(banyak orang (tidak )?(tahu|sadar|paham)|semua orang (kira|pikir)|gimana kalau|apa yang kamu|kebanyakan orang|selama ini orang)\b/i,
    type: "Contrarian Take",
    boost: 28,
  },
  // 5. High-stakes condition
  {
    regex: /\b(if you want to|if you are trying to|if you were going to|when you do this|the moment you)\b/i,
    type: "High-Stakes Condition",
    boost: 26,
  },
  {
    regex: /\b(kalau kamu (mau|ingin|sedang)|ketika kamu|saat kamu|begitu kamu|momen kamu)\b/i,
    type: "High-Stakes Condition",
    boost: 26,
  },
  // 6. Attention grabber
  {
    regex: /^(wait|hold on|stop|listen|okay so|so basically|here's the thing|let me tell you)/i,
    type: "Attention Grabber",
    boost: 24,
  },
  {
    regex: /^(tunggu|dengar|stop|oke jadi|intinya|gini ya|ini dia|coba dengar|perhatiin|ini penting)/i,
    type: "Attention Grabber",
    boost: 24,
  },
  // 7. Intense question
  {
    regex: /^(can you explain|what does|what do you|what are you|why do|what happened|how do you|tell me|who are you|what is)/i,
    type: "Intense Question",
    boost: 22,
  },
  {
    regex: /^(kenapa|mengapa|bagaimana|gimana|apa itu|apa yang|siapa|cerita dong|bisa jelaskan|apa penyebab)/i,
    type: "Intense Question",
    boost: 22,
  },
  // 8. Hot take
  {
    regex: /^(i think|in my opinion|my concern|honestly|to be honest|the truth is|the problem is)/i,
    type: "Hot Take",
    boost: 20,
  },
  {
    regex: /^(menurut (saya|aku)|jujur|sejujurnya|sebenarnya|masalahnya|yang jelas|realitanya|kalau boleh jujur)/i,
    type: "Hot Take",
    boost: 20,
  },
  // 9. Storytelling
  {
    regex: /^(so i was|when i was|years ago|back when|i remember|i used to|one time|one day)/i,
    type: "Storytelling",
    boost: 18,
  },
  {
    regex: /^(waktu itu|dulu|ingat dulu|beberapa tahun|ceritanya|suatu hari|pernah|jaman dulu|dulu waktu)/i,
    type: "Storytelling",
    boost: 18,
  },
  // 10. Dramatic event / stats
  {
    regex: /\b(died|killed|attacked|arrested|shot|stabbed|punched|pushed|dangerous|collapse|spike)\b/i,
    type: "Dramatic Event",
    boost: 20,
  },
  {
    regex: /\b(meninggal|dibunuh|diserang|ditangkap|ditembak|ditusuk|dipukul|berbahaya|kecelakaan|anjlok|melonjak)\b/i,
    type: "Dramatic Event",
    boost: 20,
  },
  {
    regex: /\b(million|billion|thousand|percent|hundred|juta|miliar|ribu|persen|triliun)\b/i,
    type: "Stat-Based Hook",
    boost: 16,
  },
];

const PAYOFF_PATTERNS: Array<{ regex: RegExp; boost: number }> = [
  {
    regex: /\b(that's why|that's the reason|and that's|so yeah|at the end of the day|bottom line|the point is)\b/i,
    boost: 16,
  },
  {
    regex: /\b(makanya|itu alasannya|jadi intinya|di akhirnya|pada intinya|kesimpulannya|intinya sih|ujungnya)\b/i,
    boost: 16,
  },
  {
    regex: /\b(believe|peace|solution|forever|love|amen|thank you|exactly|period|remember that)\b/i,
    boost: 12,
  },
  {
    regex: /\b(percaya|damai|solusi|selamanya|cinta|terima kasih|ingat itu|pasti|mantap|selesai)\b/i,
    boost: 12,
  },
  { regex: /[.!]$/, boost: 6 },
  { regex: /\?$/, boost: 2 },
];

const INTRO_PENALTY_PATTERNS = [
  /\b(what's up|welcome back|we are here|hey guys|what's going on|how's everyone|hello everyone|good morning|subscribe|hit the bell|testing one)\b/i,
  /\b(halo semua|halo guys|selamat datang|apa kabar|assalamualaikum|semangat pagi|jangan lupa (subscribe|like|komen)|support terus|welcome back|balik lagi)\b/i,
];

const FILLER_FIRST_WORDS = new Set([
  "um", "uh", "like", "so", "okay", "yeah", "well", "right", "alright",
  "eh", "em", "anu", "nah", "jadi", "terus", "trus", "ya", "tapi", "oke",
]);

const SELF_PRONOUNS = new Set(["i", "me", "my", "mine", "myself", "saya", "aku", "ku", "gue", "gua"]);
const OTHER_PRONOUNS = new Set(["you", "your", "yours", "yourself", "kamu", "kau", "lu", "lo", "anda", "kalian"]);

const EMOJI_BY_HOOK: Record<string, string> = {
  "Actionable Advice": "⚡",
  "Curiosity Gap": "💡",
  "Pattern Interrupt": "🛑",
  "Contrarian Take": "🧠",
  "High-Stakes Condition": "🎯",
  "Intense Question": "🗣️",
  "Hot Take": "🔥",
  "Storytelling": "📖",
  "Question Hook": "❓",
  "Attention Grabber": "⚡",
  "Shocking Confession": "🚨",
  "Dramatic Event": "😱",
  "Stat-Based Hook": "📊",
  "Custom Hook": "🎯",
  "Conversation": "💬",
  "Core Message": "🔥",
};

// ---- Helpers murni (dieksport untuk test offline) -----------------------------

export function clampMs(value: unknown, durationMs: number): number {
  const n = typeof value === "number" ? value : Number(value);
  if (!Number.isFinite(n)) return 0;
  return Math.round(Math.min(Math.max(n, 0), Math.max(durationMs, 0)));
}

export function cleanText(value: unknown, maxLen = 500): string {
  return String(value ?? "").replace(/\s+/g, " ").trim().slice(0, maxLen);
}

function cleanWord(w: string): string {
  return (w || "").toLowerCase().replace(/[^a-z0-9]/g, "");
}

function toTitleCase(str: string): string {
  return str.replace(/\w\S*/g, (txt) => txt.charAt(0).toUpperCase() + txt.substr(1).toLowerCase());
}

function isIdLanguage(language: string): boolean {
  return ["id", "jv", "su", "ms"].includes(String(language || "").toLowerCase());
}

export function extractKeywords(words: ClipWord[], count = 4): string[] {
  const freq: Record<string, number> = {};
  for (const w of words) {
    const clean = cleanWord(w.word);
    if (clean.length > 3 && !STOPWORDS.has(clean)) freq[clean] = (freq[clean] || 0) + 1;
  }
  return Object.keys(freq)
    .sort((a, b) => freq[b] - freq[a])
    .slice(0, count);
}

/** Normalisasi kata mentah klien: buang invalid, jepit ke durasi, urutkan. */
export function normalizeWords(raw: unknown, durationMs: number): ClipWord[] {
  if (!Array.isArray(raw)) return [];
  const dur = Math.max(0, Math.round(durationMs) || 0);
  const out: ClipWord[] = [];
  for (const item of raw.slice(0, MAX_WORDS)) {
    const o = (item ?? {}) as Record<string, unknown>;
    const start = clampMs(o.start_ms ?? o.startMs, dur);
    const end = clampMs(o.end_ms ?? o.endMs, dur);
    const word = cleanText(o.word ?? o.text, 80);
    if (!word || end <= start) continue;
    out.push({ start_ms: start, end_ms: end, word });
  }
  out.sort((a, b) => a.start_ms - b.start_ms || a.end_ms - b.end_ms);
  return out;
}

/** Kelompokkan kata menjadi kalimat utuh berdasarkan tanda baca & jeda alami. */
export function groupWordsIntoSentences(words: ClipWord[]): ClipSentence[] {
  if (!words || words.length === 0) return [];
  const sentences: ClipSentence[] = [];
  let current: ClipWord[] = [];

  const pushSentence = (hasPunctuation: boolean) => {
    sentences.push({
      start_ms: current[0].start_ms,
      end_ms: current[current.length - 1].end_ms,
      text: current.map((x) => x.word).join(" "),
      words: current,
      endsInTerminalPunctuation: hasPunctuation,
      lastWordClean: cleanWord(current[current.length - 1].word),
    });
    current = [];
  };

  for (let i = 0; i < words.length; i++) {
    const w = words[i];
    current.push(w);
    const rawWord = w.word.trim();
    const clean = cleanWord(rawWord);
    const hasPunctuation = /[.?!]$/.test(rawWord);
    const isNextWordValid = i < words.length - 1;
    const pauseAfter = isNextWordValid ? words[i + 1].start_ms - w.end_ms : 0;
    const isDangling = DANGLING_WORDS.has(clean);
    const isNaturalThoughtBoundary = pauseAfter > 850 && !isDangling && current.length >= 4;
    // Hardening untuk transkrip tanpa tanda baca: paksa batas kalimat saat
    // kalimat sudah sangat panjang, supaya window klip tetap bisa dibentuk.
    const forceSplit = !isDangling && (current.length >= 28 || w.end_ms - current[0].start_ms > 9_000);

    if (hasPunctuation || isNaturalThoughtBoundary || forceSplit || i === words.length - 1) {
      if (current.length > 0) {
        if (isDangling && i < words.length - 1 && current.length < 24 && !forceSplit) continue;
        pushSentence(hasPunctuation && !forceSplit);
      }
    }
  }

  if (current.length > 0) pushSentence(false);
  return sentences;
}

/** Deteksi jenis hook kalimat pembuka + bobot viralitasnya. */
export function detectHook(firstText: string): { type: string; boost: number } {
  const lower = firstText.toLowerCase().trim();
  let best = { type: "Conversation", boost: 0 };
  for (const pattern of HOOK_PATTERNS) {
    if (pattern.regex.test(lower)) {
      if (pattern.boost > best.boost) best = { type: pattern.type, boost: pattern.boost };
    }
  }
  return best;
}

export function scoreEmotionalIntensity(segWords: ClipWord[]): {
  totalScore: number;
  dominantEmotion: string | null;
  breakdown: Record<string, number>;
} {
  const breakdown: Record<string, number> = {};
  let total = 0;
  for (const category of Object.keys(EMOTION_WORDS)) {
    let count = 0;
    for (const w of segWords) {
      const clean = cleanWord(w.word);
      if (EMOTION_WORDS[category].has(clean) || EMOTION_WORDS[category].has(w.word.toLowerCase())) count++;
    }
    if (count > 0) {
      const weight = category === "highStakes" ? 5 : category === "conflict" || category === "surprise" ? 3 : category === "humor" ? 4 : 2;
      const catScore = count * weight;
      breakdown[category] = catScore;
      total += catScore;
    }
  }
  const dominant = Object.entries(breakdown).sort((a, b) => b[1] - a[1])[0];
  return { totalScore: Math.min(total, 35), dominantEmotion: dominant ? dominant[0] : null, breakdown };
}

export function scoreTurnTaking(segWords: ClipWord[], sentences: ClipSentence[], startIdx: number, endIdx: number): {
  turnScore: number;
  hasQA: boolean;
} {
  let turns = 0;
  let hasQA = false;
  let lastPronounGroup: string | null = null;

  for (const w of segWords) {
    const lw = cleanWord(w.word);
    let group: string | null = null;
    if (SELF_PRONOUNS.has(lw)) group = "self";
    else if (OTHER_PRONOUNS.has(lw)) group = "other";
    if (group && group !== lastPronounGroup) {
      if (lastPronounGroup) turns++;
      lastPronounGroup = group;
    }
  }

  for (let s = startIdx; s < endIdx; s++) {
    if (sentences[s].text.includes("?") && s + 1 <= endIdx && !sentences[s + 1].text.includes("?")) {
      hasQA = true;
      break;
    }
  }
  return { turnScore: Math.min(turns * 2, 12), hasQA };
}

export function scorePacingVariation(segWords: ClipWord[]): number {
  if (segWords.length < 10) return 0;
  const gaps: number[] = [];
  for (let i = 0; i < segWords.length - 1; i++) {
    gaps.push((segWords[i + 1].start_ms - segWords[i].end_ms) / 1000);
  }
  const mean = gaps.reduce((a, b) => a + b, 0) / gaps.length;
  const variance = gaps.reduce((a, b) => a + (b - mean) ** 2, 0) / gaps.length;
  const stddev = Math.sqrt(variance);
  if (stddev > 0.4) return 8;
  if (stddev > 0.25) return 5;
  if (stddev > 0.15) return 3;
  return 0;
}

export function scoreTopicCoherence(segWords: ClipWord[]): number {
  const freq: Record<string, number> = {};
  for (const w of segWords) {
    const c = cleanWord(w.word);
    if (c.length > 3 && !STOPWORDS.has(c)) freq[c] = (freq[c] || 0) + 1;
  }
  const topWords = Object.entries(freq).sort((a, b) => b[1] - a[1]).slice(0, 3);
  if (Object.keys(freq).length === 0) return 0;
  const topFreqSum = topWords.reduce((s, [, count]) => s + count, 0);
  const coherenceRatio = topFreqSum / segWords.length;
  if (coherenceRatio > 0.12) return 8;
  if (coherenceRatio > 0.08) return 5;
  if (coherenceRatio > 0.05) return 3;
  return 0;
}

/** Rencana jump-cut: buang jeda hening panjang antar ucapan. */
export function calculateJumpCuts(
  words: ClipWord[],
  clipStartMs: number,
  clipEndMs: number,
  mode: "natural" | "balanced" | "snappy" = "balanced",
): { removed: ClipRange[]; kept: ClipRange[] } {
  const silenceThreshold = mode === "natural" ? 1200 : mode === "snappy" ? 650 : 850;
  const start = Math.max(0, Math.round(clipStartMs));
  const end = Math.max(start, Math.round(clipEndMs));
  const inRange = words.filter((w) => w.end_ms > start && w.start_ms < end);
  const removed: ClipRange[] = [];
  const PAD_MS = 120;
  const MIN_REMOVED_MS = 350;

  let prevEnd = start;
  for (const w of inRange) {
    const gapStart = prevEnd;
    const gapEnd = Math.min(w.start_ms, end);
    const gap = gapEnd - gapStart - PAD_MS * 2;
    if (gapEnd > gapStart && gap >= silenceThreshold && gapEnd - gapStart >= MIN_REMOVED_MS) {
      removed.push({ start_ms: gapStart + PAD_MS, end_ms: gapEnd - PAD_MS });
    }
    prevEnd = Math.max(prevEnd, w.end_ms);
  }

  // Gabungkan removed yang berdekatan lalu hitung selisih sebagai rentang terjaga.
  removed.sort((a, b) => a.start_ms - b.start_ms);
  const merged: ClipRange[] = [];
  for (const span of removed) {
    const last = merged[merged.length - 1];
    if (last && span.start_ms <= last.end_ms) last.end_ms = Math.max(last.end_ms, span.end_ms);
    else merged.push({ ...span });
  }
  const kept: ClipRange[] = [];
  let cursor = start;
  for (const span of merged) {
    if (span.start_ms > cursor) kept.push({ start_ms: cursor, end_ms: span.start_ms });
    cursor = Math.max(cursor, span.end_ms);
  }
  if (cursor < end) kept.push({ start_ms: cursor, end_ms: end });
  return { removed: merged, kept };
}

// ---- Judul & alasan viral (dwibahasa) ----------------------------------------

function stripFillers(text: string): string {
  return text
    .replace(
      /^(that's great\.?\s*so,?\s*|well,?\s*|okay,?\s*|so,?\s*|like,?\s*|yeah,?\s*|i mean,?\s*|nah,?\s*|jadi,?\s*|terus,?\s*|ya,?\s*|oke,?\s*|tapi,?\s*)/i,
      "",
    )
    .replace(/[.?!]+$/, "")
    .trim();
}

export function generateSmartViralTitle(clipWords: ClipWord[], hookType: string, firstSentenceText: string, idLang: boolean): string {
  const fullClipText = clipWords.map((w) => w.word).join(" ");
  const lower = fullClipText.toLowerCase();

  // Pola advice: ambil frasa kuncinya langsung sebagai judul.
  const adviceMatch = fullClipText.match(
    /\b(the single biggest|the number one|the secret to|the most important thing|the best way to|how to actually|stop doing|never do|biggest mistake)\s+([a-zA-Z\s]{4,35})/i,
  );
  const adviceMatchId = fullClipText.match(
    /\b(cara terbaik|hal terpenting|rahasia (untuk|besar)|kunci (utama|sukses)|nomor satu|kesalahan terbesar|stop (lakukan|pakai)|jangan pernah)\s+([\sa-zA-Z]{4,35})/i,
  );
  const advice = adviceMatch || adviceMatchId;
  if (advice) {
    const phrase = advice[0].trim();
    return (idLang ? phrase : toTitleCase(phrase)).replace(/[.,?!]/g, "") + " ⚡";
  }

  // Pertanyaan provokatif dari kalimat pembuka.
  if (firstSentenceText.includes("?")) {
    const cleanQ = stripFillers(firstSentenceText);
    if (cleanQ.length >= 10 && cleanQ.length <= 60) {
      return (idLang ? cleanQ : toTitleCase(cleanQ)) + " ❓";
    }
  }

  // Hot take.
  const hotMatch = fullClipText.match(/\b(i think|i believe|the truth is|the problem with|nobody talks about|people don't realize)\s+([a-zA-Z\s]{4,35})/i);
  const hotMatchId = fullClipText.match(/\b(menurut (saya|aku)|jujurnya|sebenarnya|masalahnya|tidak ada yang bahas|banyak orang tidak)\s+([\sa-zA-Z]{4,35})/i);
  const hot = hotMatch || hotMatchId;
  if (hot) {
    const phrase = hot[0].trim();
    return (idLang ? phrase : toTitleCase(phrase)).replace(/[.,?!]/g, "") + " 🔥";
  }

  // Fallback topik dari kalimat pertama.
  const cleanFirst = stripFillers(firstSentenceText);
  const wordsList = cleanFirst.split(/\s+/).slice(0, 7);
  while (wordsList.length > 3 && DANGLING_WORDS.has(cleanWord(wordsList[wordsList.length - 1]))) wordsList.pop();
  const fallback = (idLang ? wordsList.join(" ") : toTitleCase(wordsList.join(" "))).replace(/[.,?!]/g, "").trim();
  const emoji = EMOJI_BY_HOOK[hookType] || "🔥";
  if (fallback.length >= 6 && !/^(that's great|he talked to him|this is what|is there a reason|i mean this|okay|well they're|jadi intinya|tunggu dulu)$/i.test(fallback)) {
    return `${fallback} ${emoji}`;
  }

  const keywords = extractKeywords(clipWords, 3);
  if (keywords.length >= 2) {
    const joined = keywords.slice(0, 2).join(idLang ? " Dan " : " And ").replace(/\b\w/g, (c) => c.toUpperCase());
    return idLang ? `Fakta Tentang ${joined} 💡` : `The Truth About ${joined} 💡`;
  }
  return idLang ? "Momen Klimaks Viral 🔥" : "Viral Climax Moment 🔥";
}

export function generateViralReason(
  hookType: string,
  openingText: string,
  closingText: string,
  dominantEmotion: string | null,
  hasQA: boolean,
  turnScore: number,
  wpm: number,
  idLang: boolean,
): string {
  const emotionLabels: Record<string, [string, string]> = {
    highStakes: ["high-stakes danger & survival", "bahaya & keselamatan tingkat tinggi"],
    surprise: ["surprise/shock moments", "momen kaget & kejutan"],
    humor: ["humor & comedic energy", "humor & energi komedi"],
    conflict: ["debate & disagreement", "debat & perbedaan pendapat"],
    empathy: ["emotional depth", "kedalaman emosional"],
    authority: ["credible claims & evidence", "klaim & bukti kredibel"],
    curiosity: ["curiosity gaps", "ruang penasaran"],
    urgency: ["urgency & stakes", "urgensi & taruhan tinggi"],
    positive: ["positive energy", "energi positif"],
    negative: ["raw intensity", "intensitas mentah"],
  };
  const parts: string[] = [];
  const open = openingText.slice(0, 40);
  const close = closingText.slice(-40);
  if (idLang) {
    parts.push(`Dibuka dengan ${hookType.toLowerCase()}: “${open}…”`);
  } else {
    parts.push(`Opens with ${hookType.toLowerCase()}: “${open}…”`);
  }
  if (dominantEmotion) {
    const label = emotionLabels[dominantEmotion];
    parts.push(label ? label[idLang ? 1 : 0] : dominantEmotion);
  }
  if (idLang) {
    if (hasQA) parts.push("tanya-jawab lengkap");
    else if (turnScore > 6) parts.push("dialog bolak-balik dinamis");
    if (wpm >= 140 && wpm <= 170) parts.push("tempo bicara ideal");
    else if (wpm > 170) parts.push("penyampaian cepat & energik");
    parts.push(`ditutup dengan “...${close}”`);
  } else {
    if (hasQA) parts.push("complete Q&A exchange");
    else if (turnScore > 6) parts.push("dynamic back-and-forth dialogue");
    if (wpm >= 140 && wpm <= 170) parts.push("optimal speech pacing");
    else if (wpm > 170) parts.push("high-energy rapid delivery");
    parts.push(`resolves with “...${close}”`);
  }
  return parts.join(" • ");
}

// ---- Mesin discovery utama ----------------------------------------------------

interface DiscoverOptions {
  language?: string;
  targetPlatform?: string;
  maxClips?: number;
}

export function discoverClips(words: ClipWord[], durationMs: number, options: DiscoverOptions = {}): DiscoverResult {
  const dur = Math.max(0, Math.round(durationMs) || 0);
  const idLang = isIdLanguage(options.language);
  const maxClips = Math.min(Math.max(Math.round(options.maxClips || 5), 1), 10);
  const platform = String(options.targetPlatform || "general").toLowerCase();

  const subtitles = buildSubtitles(words, dur);
  const jumpCut = calculateJumpCuts(words, 0, dur, "balanced");
  const empty: DiscoverResult = {
    summary: "",
    language: idLang ? "id" : "en",
    hooks: [],
    clips: [],
    subtitles,
    jump_cut: jumpCut,
  };
  if (words.length === 0) return empty;

  const sentences = groupWordsIntoSentences(words);
  if (sentences.length === 0) return empty;

  // Ringkasan faktual dari transkrip (tanpa mengarang).
  const keywords = extractKeywords(words, 5);
  const intro = sentences.slice(0, 2).map((s) => s.text).join(" ").slice(0, 220);
  empty.summary = idLang
    ? `${intro}${keywords.length ? ` — kata kunci: ${keywords.join(", ")}` : ""}`
    : `${intro}${keywords.length ? ` — keywords: ${keywords.join(", ")}` : ""}`;

  // Video pendek: seluruh video adalah satu klip.
  if (dur <= 35_000) {
    const title = generateSmartViralTitle(words, "Core Message", sentences[0].text, idLang);
    const clip: ClipCandidate = {
      start_ms: 0,
      end_ms: dur,
      title,
      caption: buildCaption(title, words, idLang),
      hashtags: buildHashtags(words, platform),
      score: 95,
      hook_type: "Core Message",
      why: idLang
        ? "Pesan utuh dari awal sampai akhir dengan dampak tinggi — cocok untuk shorts."
        : "Complete standalone message with high impact from start to finish.",
      snippet: cleanText(words.map((w) => w.word).join(" "), 200),
    };
    empty.clips = [clip];
    empty.hooks = pickHooks([clip], sentences, idLang, dur).slice(0, 3);
    return empty;
  }

  // ── Pra-hitung flag banter per kalimat ──
  const sentenceBanter = sentences.map((s) => {
    const lower = s.text.toLowerCase();
    return BANTER_PHRASES.some((phrase) => lower.includes(phrase));
  });

  // Pra-hitung: apakah sebuah kalimat boleh menjadi akhir window klip?
  // Tanda baca terminal, jeda kuat setelahnya, atau kalimat terakhir. Untuk
  // transkrip yang sama sekali tanpa tanda baca, setiap batas kalimat cukup.
  const transcriptHasPunctuation = sentences.some((s) => s.endsInTerminalPunctuation);
  const sentenceIsBoundaryEnd = sentences.map((s, idx) => {
    if (s.endsInTerminalPunctuation) return true;
    if (idx === sentences.length - 1) return true;
    if (!transcriptHasPunctuation) return true;
    return sentences[idx + 1].start_ms - s.end_ms >= 850;
  });

  const minDur = dur <= 45_000 ? Math.max(12_000, dur * 0.6) : 22_000;
  const maxDur = Math.min(dur <= 45_000 ? dur : 52_000, MAX_CLIP_MS);
  const candidates: Array<ClipCandidate & { rawScore: number }> = [];

  for (let i = 0; i < sentences.length; i++) {
    if (sentenceBanter[i]) continue;
    const firstSentence = sentences[i];
    const firstTextLower = firstSentence.text.toLowerCase().trim();

    // 1. Hard reject: pembuka yang tidak berdiri sendiri.
    if (BROKEN_START_PATTERNS.test(firstTextLower)) continue;

    // 2. Skip lead-in pertanyaan sebelum cerita high-stakes.
    if (i + 1 < sentences.length) {
      const nextTextLower = sentences[i + 1].text.toLowerCase().trim();
      const isLeadIn = firstTextLower.includes("?") ||
        /^(is there|why do you|can you explain|what does|how do you|tell me about|what happened|so you were|did you|kenapa|bagaimana|gimana|apa yang|cerita|bisa jelaskan|apa penyebab)/i.test(firstTextLower);
      const nextIsHighStakes = /\b(almost (got )?(stopped|stabbed|killed|attacked|shot|died|arrested)|had a knife|go to jail|called the police|started fighting|hampir (dibunuh|ditusuk|ditangkap)|masuk penjara|ke polisi|berantem|ada pisau)\b/i.test(nextTextLower);
      if (isLeadIn && nextIsHighStakes) continue;
    }

    // ── Skor hook ──
    let hookScore = 0;
    let hookType = "Conversation";
    const detected = detectHook(firstTextLower);
    if (detected.boost > 0) {
      hookScore = detected.boost;
      hookType = detected.type;
    }

    // Penalti obrolan pembuka / intro channel.
    if (firstSentence.start_ms < 120_000) {
      for (const re of INTRO_PENALTY_PATTERNS) {
        if (re.test(firstTextLower)) {
          hookScore -= 45;
          break;
        }
      }
    }

    // ── Cari akhir jendela terbaik untuk kalimat mulai i ──
    const stride = sentences.length > 300 ? 2 : 1;
    let bestCandForI: (ClipCandidate & { rawScore: number }) | null = null;
    let bestCandScore = -1;

    for (let j = i + 2; j < sentences.length; j += stride) {
      const windowStart = firstSentence.start_ms;
      const windowEnd = sentences[j].end_ms;
      const durationMsWindow = windowEnd - windowStart;
      if (durationMsWindow > maxDur + 4_000) break;
      if (durationMsWindow < minDur || durationMsWindow > maxDur) continue;

      const lastSentence = sentences[j];
      const lastWord = lastSentence.words[lastSentence.words.length - 1];
      const lastWordClean = cleanWord(lastWord?.word ?? "");
      if (DANGLING_WORDS.has(lastWordClean)) continue;
      if (!sentenceIsBoundaryEnd[j]) continue;

      // Kumpulkan kata jendela + cek banter.
      const windowWords: ClipWord[] = [];
      let banterCount = 0;
      for (let k = i; k <= j; k++) {
        windowWords.push(...sentences[k].words);
        if (sentenceBanter[k]) banterCount++;
      }
      if (banterCount >= 1) continue;

      // Pertanyaan harus terjawab dalam klip (<= 45% durasi).
      const windowText = windowWords.map((w) => w.word).join(" ");
      if (hookType === "Question Hook" || hookType === "Intense Question" || firstTextLower.includes("?")) {
        const qMarkIdx = windowText.indexOf("?");
        if (qMarkIdx > windowText.length * 0.45) continue;
      }

      // ── MULTI-SIGNAL SCORING ──
      let score = 52;
      score += hookScore;

      const emotionData = scoreEmotionalIntensity(windowWords);
      score += emotionData.totalScore * 1.4;
      if (emotionData.totalScore >= 10) score += 10;

      const turnData = scoreTurnTaking(windowWords, sentences, i, j);
      score += turnData.turnScore;
      if (turnData.hasQA) score += 12;

      score += scorePacingVariation(windowWords);
      score += scoreTopicCoherence(windowWords);

      const lastSentenceClean = lastSentence.text.toLowerCase().trim();
      let payoffFound = false;
      for (const pattern of PAYOFF_PATTERNS) {
        if (pattern.regex.test(lastSentenceClean)) {
          score += pattern.boost;
          payoffFound = true;
          break;
        }
      }
      if (!payoffFound) score += 4;

      const durationSec = durationMsWindow / 1000;
      const wpm = (windowWords.length / durationSec) * 60;
      if (wpm >= 140 && wpm <= 175) score += 12;
      else if (wpm >= 120 && wpm < 140) score += 6;
      else if (wpm < 120) score -= 20;
      else if (wpm > 240) score -= 10;

      if (windowWords.length < 50) score -= 15;
      if (windowWords.length >= 80) score += 6;

      score += 20 - Math.abs(durationSec - 36.0) * 0.8;

      const firstWord = cleanWord(firstSentence.words[0]?.word ?? "");
      if (FILLER_FIRST_WORDS.has(firstWord)) score -= 10;

      if (score > bestCandScore) {
        bestCandScore = score;
        const title = generateSmartViralTitle(windowWords, hookType, firstSentence.text, idLang);
        const why = generateViralReason(
          hookType,
          firstSentence.text,
          lastSentence.text,
          emotionData.dominantEmotion,
          turnData.hasQA,
          turnData.turnScore,
          wpm,
          idLang,
        );

        // Rentang skor tampil 70–98 seperti banding OpusClip.
        let displayScore = Math.round(score);
        if (hookType === "Shocking Confession" || emotionData.breakdown?.highStakes) {
          displayScore = Math.max(93, Math.min(98, Math.round(score + 18)));
        } else if (emotionData.totalScore >= 12 || turnData.hasQA) {
          displayScore = Math.max(84, Math.min(92, Math.round(score + 8)));
        } else {
          displayScore = Math.max(70, Math.min(83, Math.round(score)));
        }

        const snippet = cleanText(windowWords.map((w) => w.word).join(" "), 200);
        bestCandForI = {
          start_ms: windowStart,
          end_ms: windowEnd,
          title,
          caption: buildCaption(title, windowWords, idLang),
          hashtags: buildHashtags(windowWords, platform),
          score: displayScore,
          hook_type: hookType,
          why,
          snippet,
          rawScore: score,
        };
      }
    }

    if (bestCandForI) candidates.push(bestCandForI);
  }

  candidates.sort((a, b) => b.rawScore - a.rawScore);

  // Dedupe overlap >= 90% lalu ambil top N.
  const clips: ClipCandidate[] = [];
  for (const candidate of candidates) {
    const duplicate = clips.some((existing) => {
      const intersection = Math.max(0, Math.min(existing.end_ms, candidate.end_ms) - Math.max(existing.start_ms, candidate.start_ms));
      const shorter = Math.min(existing.end_ms - existing.start_ms, candidate.end_ms - candidate.start_ms);
      return shorter > 0 && intersection / shorter >= 0.9;
    });
    if (!duplicate) {
      const { rawScore: _raw, ...clip } = candidate;
      clips.push(clip);
    }
    if (clips.length >= maxClips) break;
  }

  const hooks = pickHooks(clips, sentences, idLang, dur).slice(0, 6);
  return { ...empty, clips, hooks };
}

function buildSubtitles(words: ClipWord[], durationMs: number): Array<ClipRange & { text: string }> {
  const sentences = groupWordsIntoSentences(words);
  const out: Array<ClipRange & { text: string }> = [];
  let lastEnd = -1;
  for (const s of sentences) {
    const start = clampMs(s.start_ms, durationMs);
    const end = clampMs(s.end_ms, durationMs);
    const text = cleanText(s.text, 300);
    if (!text || end <= start || start < lastEnd) continue;
    out.push({ start_ms: start, end_ms: end, text });
    lastEnd = end;
    if (out.length >= MAX_SUBTITLE_LINES) break;
  }
  return out;
}

function pickHooks(clips: ClipCandidate[], sentences: ClipSentence[], idLang: boolean, durationMs: number): HookResult[] {
  const hooks: HookResult[] = [];
  for (const clip of clips) {
    // Cari kalimat berhook terkuat di dalam klip sebagai teaser 10–30 detik.
    let bestStart = clip.start_ms;
    let bestBoost = -1;
    let bestType = clip.hook_type;
    for (const s of sentences) {
      if (s.start_ms < clip.start_ms || s.start_ms >= clip.end_ms) continue;
      const detected = detectHook(s.text);
      if (detected.boost > bestBoost) {
        bestBoost = detected.boost;
        bestType = detected.type;
        bestStart = s.start_ms;
      }
    }
    const windowStart = clampMs(Math.max(clip.start_ms, bestStart - 500), durationMs);
    const desired = Math.round(Math.min(Math.max(clip.end_ms - windowStart, MIN_HOOK_MS), MAX_HOOK_MS));
    const windowEnd = clampMs(windowStart + desired, durationMs);
    // Sumber < 10 detik: hook mengikuti durasi klip penuh (tidak mungkin 10-30 dtk).
    const clipLen = clip.end_ms - windowStart;
    if (windowEnd - windowStart < MIN_HOOK_MS && !(clipLen < MIN_HOOK_MS && clipLen >= 3_000 && windowEnd - windowStart >= clipLen)) continue;
    hooks.push({
      start_ms: windowStart,
      end_ms: windowEnd,
      title: clip.title,
      why: idLang
        ? `Hook ${bestType} dengan skor viralitas ${clip.score}/100 — ${clip.why}`
        : `${bestType} hook with virality score ${clip.score}/100 — ${clip.why}`,
      score: clip.score,
    });
  }
  hooks.sort((a, b) => b.score - a.score || a.start_ms - b.start_ms);
  return hooks;
}

function buildHashtags(words: ClipWord[], platform: string): string[] {
  const platformTag = platform === "tiktok" ? "#fyp" : platform === "reels" ? "#reels" : platform === "shorts" ? "#shorts" : "#viral";
  return [platformTag, "#viral", ...extractKeywords(words, 3).map((k) => `#${k}`)];
}

function buildCaption(title: string, words: ClipWord[], idLang: boolean): string {
  const snippet = cleanText(words.map((w) => w.word).join(" "), 220);
  return idLang ? `${title}\n\n${snippet}` : `${title}\n\n${snippet}`;
}

// ---- Handler HTTP -------------------------------------------------------------

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  try {
    const user = await requireUser(req);
    if (user instanceof Response) return user;
    const blocked = await assertAccountActive(SUPABASE_URL, serviceKey, user.id, json);
    if (blocked) return blocked;

    const body = await req.json().catch(() => null);
    const root = (body ?? {}) as Record<string, unknown>;
    const durationMs = Math.round(Number(root.duration_ms));
    if (!Number.isFinite(durationMs) || durationMs <= 0 || durationMs > 4 * 3600 * 1000) {
      return json({ error: "Durasi video tidak valid." }, 400);
    }
    const words = normalizeWords(root.words, durationMs);
    const language = cleanText(root.language ?? "id", 12) || "id";
    const targetPlatform = cleanText(root.target_platform ?? "general", 16) || "general";
    const maxClips = Number(root.max_clips ?? 5);

    const result = discoverClips(words, durationMs, { language, targetPlatform, maxClips });
    const noSpeech = words.length === 0;
    return json({
      ok: true,
      engine: "flowgen-clip-transcript-v1",
      no_speech: noSpeech,
      duration_ms: durationMs,
      language: result.language,
      summary: result.summary,
      words,
      subtitles: result.subtitles,
      hooks: result.hooks,
      clips: result.clips,
      jump_cut: result.jump_cut,
    });
  } catch (e) {
    console.error("clip-discover failed", e instanceof Error ? e.name : "unknown");
    return json({ error: "Analisis klip gagal. Periksa koneksi lalu coba lagi." }, 500);
  }
});
