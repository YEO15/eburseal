# EburSeal Serif

Font used to fill in diplomas from an institution's template (task 21). Bundled with the
application so that every server renders the same diploma, with no system font involved.

- Source: Libre Baskerville, by The Libre Baskerville Project Authors
  (https://github.com/impallari/Libre-Baskerville), from https://github.com/google/fonts (ofl/librebaskerville).
- Licence: SIL Open Font License 1.1 (OFL.txt).
- Changes: static instances (weights 400 and 700, italic 400) cut from the variable font with
  fontTools `varLib.instancer`, then renamed "EburSeal Serif", as the licence requires for a
  modified version of a font with a Reserved Font Name.
- Coverage checked: French, and the Latin letters of West African names (Ɛ ɛ Ɔ ɔ Ŋ ŋ, tildes).
