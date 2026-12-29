// 全データのバックアップ（JSON 1 ファイル）。Web 版の書き出しボタンも同じ形で出す。
//   { app:"SVT", format:1, from, appVersion, exportedAt, lastSeries, series:[], matches:[], decks:[ {…, img: data URL または null} ] }
export const FORMAT = 1;

/** 写真で大きくなるので、デッキ 1 件ずつの小分けで返す */
export function* backupParts({ matches, decks, series, last }, { appVersion, photoData }){
  const head = { app: "SVT", format: FORMAT, from: "android", appVersion,
    exportedAt: new Date().toISOString(), lastSeries: last || null, series, matches };
  yield JSON.stringify(head).slice(0, -1) + ',"decks":[';
  for (let i = 0; i < decks.length; i++)
    yield (i ? "," : "") + JSON.stringify({ ...decks[i], img: photoData(decks[i].img) });
  yield "]}";
}

/** 読めたら { matches, decks, series, last }、だめなら { error }。ここでは何も書き換えない */
export function parseBackup(text, classIds){
  let o;
  try { o = JSON.parse(text.replace(/^\uFEFF/, "")); }
  catch { return { error: "JSONとして読めません。ファイルが途中で切れているか、別のファイルです。" }; }
  if (!o || o.app !== "SVT") return { error: "SVTのバックアップではありません。" };
  if (!(o.format <= FORMAT)) return { error: "新しい版のアプリで作ったバックアップです。アプリを更新してください。" };
  const isList = a => Array.isArray(a) && a.every(x => x && typeof x === "object" && x.id != null);
  if (!isList(o.matches) || !isList(o.decks) || !isList(o.series)) return { error: "バックアップの中身が壊れています。" };
  if (o.decks.some(d => !classIds.includes(d.classId))) return { error: "バックアップに、不明なクラスのデッキがあります。" };
  // 写真の形をしていないものは外して、枚数を知らせる（1 枚のために全体を止めない）
  let badPhotos = 0;
  const decks = o.decks.map(d => {
    if (!d.img) return { ...d, img: null };
    if (/^data:image\/(jpeg|png|webp|gif);base64,[A-Za-z0-9+/]{4}/.test(d.img)) return d;
    badPhotos++;
    return { ...d, img: null };
  });
  return { matches: o.matches, decks, series: o.series,
    last: typeof o.lastSeries === "string" ? o.lastSeries : null, badPhotos };
}
