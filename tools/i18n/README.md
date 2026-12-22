# Translation tools / Translation Tool

These commands use only the Python 3.10+ standard library. They need neither a JDK nor an Android SDK and can be run from the repository root.

These commands rely only on the Python 3.10+ Standard Library and do not require JDK or Android SDK to run at the repository root directory.

```sh
python3 tools/i18n/translations.py check
python3 tools/i18n/translations.py export --output translations.csv
python3 -m unittest discover -s tools/i18n -v
```

## Resource checks / resource check

`check` compares `string`, `plurals` and `string-array` entries in `strings*.xml` with the default English `values/` folder. It reports missing and extra keys by resource type, allows entries to move between files, and excludes default entries marked `translatable="false"`. It also detects malformed XML, duplicate resources, invalid plural quantities, a missing plural `other` item, array length differences and dropped format arguments.

The placeholder check is intentionally lightweight: it compares the **number** of substitutions in strings, array items and the plural `other` form. A literal percent written as `%%` is text rather than a substitution and is not counted. It does not require a particular argument order and does not compare every plural form. Languages may use different plural categories; for example, Arabic uses six categories and its `one` and `two` forms may omit a numeric argument. Array lengths must match, but plural category sets need not match English.

The Persian catalog has received an initial linguistic review. Review it in context on a device before release, especially security, privacy, payments and irreversible actions.

Language folders are discovered automatically, including legacy Android language codes and BCP 47 folders such as `values-b+zh+Hant`. Configuration overlays such as `values-night` and `values-zh-v31` are ignored. Arabic and Persian are among them and are written right-to-left. `check` prints the number of languages it actually discovers, so this file does not repeat that number.

Exit codes are **0** for success, **1** for reported translation differences and **2** for invalid resources or I/O errors. The `cli (Python)` job in [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) runs these tests and this check on Python 3.12.

This tool does **not** replace `app/src/test/.../StringResourcesTest.kt`. The JVM tests remain authoritative for exact placeholder sets where applicable, CLDR plural categories and app language registration. Folder discovery alone cannot prove that a language is registered by the app. Run the JVM tests after editing translations:

```sh
./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.i18n.StringResourcesTest'
```

`check` is based on the English `values/`, comparing string, complex number and string arrays in each language `strings*.xml`, reporting missing and redundant key by resource type. entries can be moved across files; entries marked in English as `translatable="false"` are not compared. The tool also checks XML syntax, duplicate resources, illegal plural word, missing `other`, array length differences and format missing parameters.

Placeholder check only ** numbers compared to **: `other` entries that cover normal strings, arrays and complex numbers, and text writing is not marked by a word percentage (`%%`) that includes replacement parameters, does not require a consistent sequence of parameters, and does not force the alignment of all complex numbers. Different languages can use different plural categories, such as Arabic, which has six categories, and `one`, `two`, which do not write numerical parameters. The length of the arrays must be consistent, and the collection of complex categories does not require consistency with English.

The tool automatically finds a language directory that supports the old Anjo language code and a BCPK2KT directory such as BCP2KT, ignoring configurations such as `values-night`, `values-zh-v31`. Where Arabic and Persian are written from right to left; several languages were actually found printed by `check`, where no dead numbers are written.

Return code:**0** To pass,**1** The blogger says that the translation is not the same as the translation.**2** Could not close temporary folder: %s [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) It's... `cli (Python)` job Yes. Python 3.12 Run tool testing and resource checking.

This tool ** cannot replace ** `app/src/test/.../StringResourcesTest.kt`. The precise placeholders set, the CLDR plural rule and the App language registration are still based on the JVM test; it was only found that the resource directory did not prove that the language was registered in App. Modify the translation to run the JVM test above.

## Reference CSV / translation comparison

`export` writes UTF-8 CSV with a BOM for spreadsheet applications. Its columns are:

- `key`, `type`: resource name and type.
- `item`: blank for a string, a quantity for a plural, or a zero-based array index.
- `source`: default English file relative to the resource directory.
- `context`: XML comments immediately before the English entry.
- One column per discovered resource folder: `values`, `values-zh`, `values-b+zh+Hant`, then the other languages, including `values-ar`.

Each plural quantity and array item gets its own row. Quantities used only by a translation are included; missing items remain blank rather than being filled with English. Inline XML, Android backslash escapes, placeholders, commas, newlines and right-to-left text are preserved as cell content. The parent directory of `--output` must exist, and an existing file is overwritten.

The CSV is for reading and translation review only, **not for automatic import**. Do not commit generated CSV files. Edit the XML resources, preserve their escaping and formatting arguments, then run both the Python checks and the JVM resource tests.

`export` generation of CSV with UTF-8 BOM to facilitate the opening of the table software. Columns include:

- `key`, `type`: Name and type of resource.
- `item`: Strings leave blank, complex numbers fill numerical terms, arrays fill subscripts starting from scratch.
- `source`: Path to the English source file relative to the resource directory.
- `context`: The current adjacent XML comment for English.
- A column of each resource catalogue actually found: `values`, `values-zh`, `values-b+zh+Hant`, followed by other languages including `values-ar`.

Each complex number of words and arrays is a separate line; complex number of words used only in a language are also exported, missing entries are left blank and English is not automatically returned. Inline XML, Andre's backslash switch, placeholders, commas, line breaks and left-to-right text are kept in cells. The parent directory of `--output` must already exist and the same name file will be overwritten.

CSV for reading and translation only. ** does not support the automatic import of **, generated CSV. Do not submit to the repository. When contributing to the translation, change the XML to retain the transliteration and formatting parameters, and run the Python check and JVM resource test.
