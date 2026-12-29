// 記録の置き場所。Android 側（Store.java）のファイルに、記録・デッキ・シリーズを 1 つにまとめて書く。
const A = window.Android;
let cur = { v: 1, matches: [], decks: [], series: [], last: null };
let queued = false;

const PHOTO = "/photo/";

/** 起動時に 1 回。from は "ok" / "new"（まだ記録がない）/ "prev"（1 つ前に戻した）/ "broken"（読めなかった） */
export function loadAll(){
  const text = A.load(), from = A.status();
  if (text) cur = { ...cur, ...JSON.parse(text) };
  // クラウドの自動バックアップから戻したときは写真がない。クラスの絵を出せるように外す
  cur.decks = cur.decks.map(d => isPhoto(d.img) && !A.photoExists(d.img.slice(PHOTO.length)) ? { ...d, img: null } : d);
  return { ...cur, from };
}

/** 同じ操作の中で続けて呼ばれた分は、まとめて 1 回で書く（途中の状態を残さない） */
export function save(part){
  Object.assign(cur, part);
  if (queued) return;
  queued = true;
  queueMicrotask(() => {
    queued = false;
    if (!A.save(JSON.stringify(cur)))
      alert("保存に失敗しました（端末の空き容量不足の可能性）。\n空きを増やしてから、もう一度操作してください。");
  });
}

export const getLast = () => cur.last;
export const usageMB = () => A.usage() / 1024 / 1024;
export const version = () => A.version();

const isPhoto = v => typeof v === "string" && v.startsWith(PHOTO);

/** 新しく付いた写真（data URL）をファイルにし、デッキには場所だけを残す。1 枚でも失敗したら例外 */
export function storePhotos(decks){
  return decks.map(d => {
    if (!d.img || isPhoto(d.img)) return d;
    const name = A.photoPut(d.img);
    if (!name) throw new Error("photo");
    return { ...d, img: PHOTO + name };
  });
}

/** バックアップに入れる data URL。読めなければ null */
export const photoData = img => isPhoto(img) ? A.photoGet(img.slice(PHOTO.length)) || null : img || null;

/** 保存先を選んでもらって書き出す。"ok" / "cancel" / "error" を返す */
export function exportFile(name, mime, parts){
  return new Promise(done => {
    let first = true;
    for (const p of parts) {
      if (!A.exportWrite(p, first)) return done("error");
      first = false;
    }
    window.svtSaved = r => { window.svtSaved = null; done(r); return true; };
    A.exportTo(name, mime);
  });
}
