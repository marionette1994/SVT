// CSV の読み書きが、いまの Web 版（リポジトリ直下の index.html）と同じ結果になることを確かめる。データは作り物。
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { backupParts, parseBackup } from "../src/backup.js";

process.env.TZ = "Asia/Tokyo";
const read = p => readFileSync(new URL(p, import.meta.url), "utf8").replace(/\r\n/g, "\n");
const cut = (s, from, to) => { const i = s.indexOf(from), j = s.indexOf(to); assert.ok(i >= 0 && j > i, from); return s.slice(i, j); };
const consts = s => cut(s, "const CLASSES", "const GOLD");
const logic = s => cut(s, "/* ── 日時 ── */", "/* ── 集計ヘルパ ── */");
const webSrc = read("../../../index.html"), appSrc = read("../src/app.jsx");

let blob; // Web 版は Blob を作ってダウンロードするので、その中身を受け取る
const a = { click(){}, remove(){} };
const web = new Function("Blob", "URL", "document", "setTimeout", consts(webSrc) + logic(webSrc) + "return { downloadCSV, importCSV, CLASSES };")(
  class { constructor(p){ blob = p.join(""); } }, { createObjectURL: () => "" },
  { createElement: () => a, body: { appendChild(){} } }, () => {});
const app = new Function(consts(appSrc) + logic(appSrc) + "return { buildCSV, importCSV, CLASSES };")();

const series = [{ id: "s1", name: "ローテ/11月" }, { id: "s2", name: 'カンマ, と "引用"' }];
const decks = [{ id: "d1", name: "魔手", classId: "witch", seriesId: "s1", img: null }];
const matches = Array.from({ length: 40 }, (_, i) => ({ id: "m" + i, ts: new Date(Date.UTC(2026, 10, 1, 0, i * 7)).toISOString(),
  seriesId: [null, "s1", "s2"][i % 3], result: i % 2 ? "win" : "loss", order: i % 4 < 2 ? "first" : "second", deckId: "d1",
  deckName: i % 5 ? "魔手" : "改行\nあり", myClass: "witch", oppClass: app.CLASSES[i % 7].id, oppType: i % 3 ? 'アグロ, "速"' : "" })).reverse();

// SVRecorder の MainActivity.kt doExport と同じ書式（Store.kt の Classes.name・全項目を引用符で囲む・BOM・CRLF）
const recorder = "\uFEFF" + [["日時","シリーズ","結果","先攻後攻","自分のデッキ","自分のクラス","相手のクラス","相手のデッキタイプ"],
  ["2026-12-01 21:05","テスト環境","勝利","先攻","","エルフ","ネメシス",""],
  ["2026-12-01 21:15","テスト環境","敗北","後攻","テストデッキ","ナイトメア","ビショップ","コントロール"],
  ["2026-12-01 21:15","テスト環境","敗北","後攻","テストデッキ","ナイトメア","ビショップ","コントロール"],
  ["2026-12-01 21:25","","敗北","後攻","","","ロイヤル",""]].map(r => r.map(c => `"${c}"`).join(",")).join("\r\n");

const noId = r => JSON.parse(JSON.stringify(r), (k, v) => /^(id|deckId|seriesId)$/.test(k) && v ? "id" : v);

test("CSV の書き出しが Web 版と 1 文字も違わない", () => {
  for (const f of ["all", "none", "s1", "s2"]) {
    const n = web.downloadCSV(matches, series, f), r = app.buildCSV(matches, series, f);
    assert.equal(r.csv, blob); assert.equal(r.count, n); assert.equal(r.name, a.download);
  }
});
test("CSV の取り込み（追加・置き換え・重複）が Web 版と同じ", () => {
  web.downloadCSV(matches, series, "all");
  for (const csv of [blob, recorder, "", "a,b\r\n1,2"]) for (const mode of ["merge", "replace"])
    for (const ex of [{ matches: [], decks: [], series: [] }, { matches: matches.slice(0, 9), decks, series }])
      assert.deepEqual(noId(app.importCSV(csv, ex, mode)), noId(web.importCSV(csv, ex, mode)));
});
test("SVRecorder の CSV：空のデッキ名はクラス名、重複はスキップ、クラス不明はエラー", () => {
  const r = app.importCSV(recorder, { matches: [], decks: [], series: [] }, "merge");
  assert.deepEqual([r.added, r.skipped, r.newS, r.newD, r.errors.length], [2, 1, 1, 2, 1]);
  assert.ok(r.decks.some(d => d.name === "エルフ"));
});
test("バックアップは、読み戻すと元と同じ（写真・並び順・対戦のないデッキも）", () => {
  const img = "data:image/jpeg;base64,/9j/4AAQ";
  const all = { matches, series, last: "s2", decks: [...decks, { id: "d2", name: "未使用", classId: "elf", seriesId: null, img: "/photo/x.jpg" }] };
  const text = [...backupParts(all, { appVersion: "t", photoData: v => v && img })].join("");
  const r = parseBackup(text, app.CLASSES.map(c => c.id));
  assert.deepEqual(r, { matches, series, last: "s2", badPhotos: 0, decks: [decks[0], { ...all.decks[1], img }] });
  const none = [...backupParts({ matches: [], decks: [], series: [] }, { photoData: v => v })].join("");
  assert.deepEqual(parseBackup(none, []).decks, []);
});
test("別のファイル・壊れたファイル・新しい形式は、理由を返して断る", () => {
  const ids = app.CLASSES.map(c => c.id);
  for (const t of ["", "{", "null", "[]", '{"app":"X"}', '{"app":"SVT","format":2}', '{"app":"SVT","format":1,"matches":[1],"decks":[],"series":[]}',
    '{"app":"SVT","format":1,"matches":[],"decks":[{"id":"d","classId":"?"}],"series":[]}']) assert.ok(parseBackup(t, ids).error, t);
});
