# QuestNav headset app

The app that runs on the Quest isn't stored in this repository, because it's larger than GitHub's
100 MiB file limit. **Download it from this repository's Releases page:**

**[questnav-26a13b4-dev.apk](https://github.com/Adambots-245/SystemCoreTest/releases/download/questnav-app-26a13b4-dev/questnav-26a13b4-dev.apk)** (106 MB)

From a terminal, in this folder:

```sh
curl -L -O https://github.com/Adambots-245/SystemCoreTest/releases/download/questnav-app-26a13b4-dev/questnav-26a13b4-dev.apk
```

(In Windows PowerShell, type `curl.exe` instead of `curl`.)

## Check it

```sh
shasum -a 256 questnav-26a13b4-dev.apk                  # macOS
sha256sum questnav-26a13b4-dev.apk                      # Linux
certutil -hashfile questnav-26a13b4-dev.apk SHA256      # Windows
```

The result must be:

```
84e3393719d24928c519f5a829f2a6b21421dfb50a9b4cb18f2debe0593deebc
```

## Install it

Install it with `adb install questnav-26a13b4-dev.apk`. The full steps, including developer mode, are in
[Testing-Guide.md](../../docs/quest-localization/Testing-Guide.md#part-2-set-up-the-headset).

An `.apk` in this folder is git-ignored, so it won't be committed by accident.

## Where it comes from

- **Why this version:** it matches the `26a13b4-dev` robot library this branch uses. QuestNav's own
  download of it expires on December 4, 2026, so a copy is attached to our Release.
- **Source:** [QuestNav](https://github.com/QuestNav/QuestNav) commit
  [`26a13b4`](https://github.com/QuestNav/QuestNav/commit/26a13b4c80b169d2f9eed69b407f5c6a4bd72ff5),
  built by its [CI run 45912685971](https://github.com/QuestNav/QuestNav/actions/runs/45912685971). The
  checksum matches the one published with that build. The file is unmodified.
- **License:** MIT, see [LICENSE-QuestNav.txt](LICENSE-QuestNav.txt). The app also contains Unity and
  Meta components under their own licenses.
