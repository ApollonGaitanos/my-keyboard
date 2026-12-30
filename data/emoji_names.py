"""Φτιάχνει το ευρετήριο αναζήτησης των emoji από τα ονόματα του Unicode CLDR.

    python3 data/emoji_names.py <φάκελος>

Ο φάκελος θέλει τα annotations.json του https://github.com/unicode-org/cldr-json ως el.json, en.json
(cldr-annotations-full) και el-derived.json, en-derived.json (cldr-annotations-derived-full).
Γράφει το res/raw/emoji_names.txt: emoji, tab, λέξεις χωρίς τόνους, πρώτα οι ελληνικές.
"""
import json
import pathlib
import re
import sys
import unicodedata

RAW = pathlib.Path(__file__).resolve().parent.parent / "android/app/src/main/res/raw"
SKIP = set("και με σε το τα τη την τον του της των ο η οι ένα μια στο στη στην από για που of with and the an on in at to".split())
# Όπως τα λέμε, όταν το επίσημο όνομα δεν αρκεί.
EXTRA = {
    "😂": "χαχα λολ lol haha", "🤣": "χαχα λολ lol haha", "😭": "κλαμα κλαιω", "😘": "φιλι φιλακι", "😍": "ερωτας ερωτευμενος",
    "❤️": "αγαπη love", "👍": "οκ ναι μπραβο ok yes", "👎": "οχι no", "🙏": "ευχαριστω παρακαλω προσευχη thanks please",
    "🔥": "τελειο lit", "🎉": "χρονια πολλα γιορτη", "🎂": "χρονια πολλα γενεθλια", "😴": "υπνος καληνυχτα", "🤔": "σκεφτομαι χμμ hmm",
    "😡": "θυμος νευρα", "💪": "δυναμη", "🍻": "μπυρες μπιρες", "🍺": "μπυρα μπιρα", "☕": "καφες", "🇬🇷": "ελλαδα", "🚗": "αμαξι αυτοκινητο",
}


def plain(s):
    s = unicodedata.normalize("NFD", s.lower())
    return "".join(c for c in s if not unicodedata.combining(c)).replace("ς", "σ")


def load(folder, lang):
    names = {}
    for name, key in ((f"{lang}-derived.json", "annotationsDerived"), (f"{lang}.json", "annotations")):
        for e, v in json.loads((folder / name).read_text())[key]["annotations"].items():
            names[e.replace("\ufe0f", "")] = v.get("tts", []) + v.get("default", [])
    return names


def main():
    folder = pathlib.Path(sys.argv[1])
    el, en = load(folder, "el"), load(folder, "en")
    skip = {plain(w) for w in SKIP}
    out, missing = [], 0
    for line in (RAW / "emoji.txt").read_text().strip().splitlines():
        for e in line.split("\t")[1].split(" "):
            k = e.replace("\ufe0f", "")
            words = [plain(EXTRA.get(e, ""))] + [plain(t) for t in el.get(k, []) + en.get(k, [])]
            words = [w for t in words for w in re.findall(r"\w+", t) if len(w) > 1 and w not in skip]
            missing += not words
            out.append(e + "\t" + " ".join(dict.fromkeys(words)))
    (RAW / "emoji_names.txt").write_text("\n".join(out) + "\n")
    print(len(out), "emoji,", missing, "χωρίς όνομα")


main()
