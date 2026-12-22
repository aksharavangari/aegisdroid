# AegisDroid Third-Party Notices

AegisDroid is licensed under the MIT License (see `LICENSE`). The MIT license
applies to the original AegisDroid code and content. Third-party components
are distributed under their own licenses, as listed below. No third-party
component has been relicensed, and no copyleft third-party blocklist, extension
or engine has been bundled into this repository.

## Build tooling bundled in the repository

- Gradle wrapper scripts (`launcher/android/gradlew`, `launcher/android/gradlew.bat`)
  and `launcher/android/gradle/wrapper/gradle-wrapper.jar`.
  The jar contains the Apache License 2.0 text in `META-INF/LICENSE`.
  Gradle and the Gradle wrapper are distributed under the Apache License 2.0.
- Android Gradle Plugin, `com.android.tools.build:gradle:8.7.3` — Apache-2.0
  (verified against its Maven POM at `https://dl.google.com/dl/android/maven2/`).
- Kotlin Gradle plugin, `org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.21` —
  Apache-2.0 (verified against its Maven POM at `https://repo1.maven.org/maven2/`).
- Kotlin standard library, `org.jetbrains.kotlin:kotlin-stdlib:2.0.21` —
  Apache-2.0 (verified against its Maven POM at
  `https://repo1.maven.org/maven2/`).

## Android libraries

Runtime (shipped in the debug APK):

- `androidx.appcompat:appcompat:1.6.1` — Apache-2.0 (verified against its
  Google Maven POM). Its transitive AndroidX dependencies
  (appcompat-resources, activity, annotation, collection, core, core-ktx,
  cursoradapter, drawerlayout, emoji2, emoji2-views-helper, fragment,
  lifecycle-runtime, lifecycle-viewmodel, resourceinspection-annotation,
  savedstate) are distributed under Apache-2.0 (verified against their
  Google Maven POMs).

Test-only (not shipped in the APK; used by unit and instrumentation tests):

- `junit:junit:4.13.2` — Eclipse Public License 1.0 (test-only).
- `org.hamcrest:hamcrest-core:1.3` (transitive dependency of `junit:junit:4.13.2`, test-only) — BSD-3-Clause (the license text is included in the jar's `LICENSE.txt`).
- `org.json:json:20231013` — Public Domain ("JSON in Java" by Doug Crockford)
  (test-only).
- `androidx.test.ext:junit:1.1.5` — Apache-2.0 (verified against its Google
  Maven POM).
- `androidx.test.espresso:espresso-core:3.5.1` — Apache-2.0 (verified against
  its Google Maven POM). Transitive test dependencies declared by it include
  `org.hamcrest:hamcrest-library:1.3` and `org.hamcrest:hamcrest-integration:1.3`
  (BSD-3-Clause, same as hamcrest-core), and `androidx.test:core:1.5.0`,
  `androidx.test:runner:1.5.2`, `androidx.test.espresso:espresso-idling-resource:3.5.1`,
  `androidx.annotation:annotation:1.2.0` (Apache-2.0), plus `javax.inject:javax.inject:1`,
  `com.google.code.findbugs:jsr305:2.0.2`, `com.squareup:javawriter:2.1.1`,
  and `org.jetbrains.kotlin:kotlin-stdlib:1.7.10` (test-only).
- `androidx.test:monitor` and other transitive AndroidX artifacts used by the
  test libraries — Apache-2.0. `androidx.test:monitor` was verified against
  its Google Maven POM (version 1.6.1).

## Python dependencies

Runtime dependencies (see `pyproject.toml` and `uv.lock`):

- `rich` 15.0.0 — MIT
- `typer` 0.27.3 — MIT
- `pydantic` 2.14.2 and `pydantic-core` 2.50.2 — MIT
- `shellingham` 1.5.4 — ISC License
- `pygments` 2.21.0 — BSD-2-Clause
- `typing-extensions` 4.16.0 — PSF-2.0
- `typing-inspection` 0.4.4 — MIT
- `annotated-doc` 0.0.5 — MIT
- `annotated-types` 0.8.0 — MIT
- `markdown-it-py` 4.2.0 — MIT
- `mdurl` 0.1.2 — MIT

Windows-only runtime dependency (pulled in by `typer`):

- `colorama` 0.4.6 — BSD-3-Clause

Development/test dependencies (see `requirements.txt` and the installed
metadata of the locked versions):

- `pytest` 9.2.0 — MIT
- `pytest-mock` 3.14.0+ (`requirements.txt` floor) / 3.17.0 (installed metadata) — MIT
- `pluggy` 1.7.0 — MIT
- `iniconfig` 2.3.1 — MIT
- `packaging` 26.3 — Apache-2.0 OR BSD-2-Clause

License evidence for the Python dependencies was taken from the installed
package metadata (`*.dist-info/METADATA`) for the locked versions, from the
PyPI JSON API for `pytest-mock` and `colorama`, and from the package
classifiers/metadata of the remaining packages.

## Project data and curated lists

- `config/ad_domains.json` and the byte-identical bundled copy
  `launcher/android/app/src/main/assets/ad_domains.json` are "AegisDroid
  Curated" content authored for this project. They are not copied from
  third-party blocklists (AdAway, StevenBlack, OISD, HaGeZi, etc.).
- `config/package_intelligence.json` stores short, original evidence
  summaries with `source_url` citations to third-party sources. Those source
  projects are not bundled; their licenses were not verified. Only factual
  summaries and links are recorded.
- Locales (`locales/*.json`) contain original project strings.

## Preserved copyright and license notices

- The Gradle wrapper jar carries the Apache-2.0 license terms in
  `META-INF/LICENSE` (the canonical full Apache-2.0 text, including the
  appendix, is reproduced in the "Full Apache License 2.0 text" section below).
- `org.hamcrest:hamcrest-core:1.3` carries its BSD license in the jar's
  `LICENSE.txt`: "Copyright (c) 2000-2006, www.hamcrest.org".
- `junit:junit:4.13.2` ships its Eclipse Public License 1.0 text in
  `LICENSE-junit.txt` inside the jar.
- `org.json:json:20231013` is released as Public Domain.
- The Python dependencies declare their licenses in their package metadata
  (`*.dist-info/METADATA`) or PyPI metadata.

## Out of scope for this repository

The project documentation records evaluations of third-party blocklists
(AdAway, StevenBlack, OISD, HaGeZi) and deliberately does not bundle them,
because those lists are distributed under licenses that are not compatible
with the MIT license of this repository.

## Full Apache License 2.0 text

The Gradle wrapper artifacts (`launcher/android/gradlew`, `launcher/android/gradlew.bat`,
`launcher/android/gradle/wrapper/gradle-wrapper.jar`) and the Apache-2.0-licensed build
tooling listed above are distributed under the Apache License 2.0. The jar carries the
license text in `META-INF/LICENSE`. The full license text is reproduced below for
completeness.

                                 Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/

   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

   1. Definitions.

      "License" shall mean the terms and conditions for use, reproduction,
      and distribution as defined by Sections 1 through 9 of this document.

      "Licensor" shall mean the copyright owner or entity authorized by
      the copyright owner that is granting the License.

      "Legal Entity" shall mean the union of the acting entity and all
      other entities that control, are controlled by, or are under common
      control with that entity. For the purposes of this definition,
      "control" means (i) the power, direct or indirect, to cause the
      direction or management of such entity, whether by contract or
      otherwise, or (ii) ownership of fifty percent (50%) or more of the
      outstanding shares, or (iii) beneficial ownership of such entity.

      "You" (or "Your") shall mean an individual or Legal Entity
      exercising permissions granted by this License.

      "Source" form shall mean the preferred form for making modifications,
      including but not limited to software source code, documentation
      source, and configuration files.

      "Object" form shall mean any form resulting from mechanical
      transformation or translation of a Source form, including but
      not limited to compiled object code, generated documentation,
      and conversions to other media types.

      "Work" shall mean the work of authorship, whether in Source or
      Object form, made available under the License, as indicated by a
      copyright notice that is included in or attached to the work
      (an example is provided in the Appendix below).

      "Derivative Works" shall mean any work, whether in Source or Object
      form, that is based on (or derived from) the Work and for which the
      editorial revisions, annotations, elaborations, or other modifications
      represent, as a whole, an original work of authorship. For the purposes
      of this License, Derivative Works shall not include works that remain
      separable from, or merely link (or bind by name) to the interfaces of,
      the Work and Derivative Works thereof.

      "Contribution" shall mean any work of authorship, including
      the original version of the Work and any modifications or additions
      to that Work or Derivative Works thereof, that is intentionally
      submitted to Licensor for inclusion in the Work by the copyright owner
      or by an individual or Legal Entity authorized to submit on behalf of
      the copyright owner. For the purposes of this definition, "submitted"
      means any form of electronic, verbal, or written communication sent
      to the Licensor or its representatives, including but not limited to
      communication on electronic mailing lists, source code control systems,
      and issue tracking systems that are managed by, or on behalf of, the
      Licensor for the purpose of discussing and improving the Work, but
      excluding communication that is conspicuously marked or otherwise
      designated in writing by the copyright owner as "Not a Contribution."

      "Contributor" shall mean Licensor and any individual or Legal Entity
      on behalf of whom a Contribution has been received by Licensor and
      subsequently incorporated within the Work.

   2. Grant of Copyright License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      copyright license to reproduce, prepare Derivative Works of,
      publicly display, publicly perform, sublicense, and distribute the
      Work and such Derivative Works in Source or Object form.

   3. Grant of Patent License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      (except as stated in this section) patent license to make, have made,
      use, offer to sell, sell, import, and otherwise transfer the Work,
      where such license applies only to those patent claims licensable
      by such Contributor that are necessarily infringed by their
      Contribution(s) alone or by combination of their Contribution(s)
      with the Work to which such Contribution(s) was submitted. If You
      institute patent litigation against any entity (including a
      cross-claim or counterclaim in a lawsuit) alleging that the Work
      or a Contribution incorporated within the Work constitutes direct
      or contributory patent infringement, then any patent licenses
      granted to You under this License for that Work shall terminate
      as of the date such litigation is filed.

   4. Redistribution. You may reproduce and distribute copies of the
      Work or Derivative Works thereof in any medium, with or without
      modifications, and in Source or Object form, provided that You
      meet the following conditions:

      (a) You must give any other recipients of the Work or
          Derivative Works a copy of this License; and

      (b) You must cause any modified files to carry prominent notices
          stating that You changed the files; and

      (c) You must retain, in the Source form of any Derivative Works
          that You distribute, all copyright, patent, trademark, and
          attribution notices from the Source form of the Work,
          excluding those notices that do not pertain to any part of
          the Derivative Works; and

      (d) If the Work includes a "NOTICE" text file as part of its
          distribution, then any Derivative Works that You distribute must
          include a readable copy of the attribution notices contained
          within such NOTICE file, excluding those notices that do not
          pertain to any part of the Derivative Works, in at least one
          of the following places: within a NOTICE text file distributed
          as part of the Derivative Works; within the Source form or
          documentation, if provided along with the Derivative Works; or,
          within a display generated by the Derivative Works, if and
          wherever such third-party notices normally appear. The contents
          of the NOTICE file are for informational purposes only and
          do not modify the License. You may add Your own attribution
          notices within Derivative Works that You distribute, alongside
          or as an addendum to the NOTICE text from the Work, provided
          that such additional attribution notices cannot be construed
          as modifying the License.

      You may add Your own copyright statement to Your modifications and
      may provide additional or different license terms and conditions
      for use, reproduction, or distribution of Your modifications, or
      for any such Derivative Works as a whole, provided Your use,
      reproduction, and distribution of the Work otherwise complies with
      the conditions stated in this License.

   5. Submission of Contributions. Unless You explicitly state otherwise,
      any Contribution intentionally submitted for inclusion in the Work
      by You to the Licensor shall be under the terms and conditions of
      this License, without any additional terms or conditions.
      Notwithstanding the above, nothing herein shall supersede or modify
      the terms of any separate license agreement you may have executed
      with Licensor regarding such Contributions.

   6. Trademarks. This License does not grant permission to use the trade
      names, trademarks, service marks, or product names of the Licensor,
      except as required for reasonable and customary use in describing the
      origin of the Work and reproducing the content of the NOTICE file.

   7. Disclaimer of Warranty. Unless required by applicable law or
      agreed to in writing, Licensor provides the Work (and each
      Contributor provides its Contributions) on an "AS IS" BASIS,
      WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
      implied, including, without limitation, any warranties or conditions
      of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A
      PARTICULAR PURPOSE. You are solely responsible for determining the
      appropriateness of using or redistributing the Work and assume any
      risks associated with Your exercise of permissions under this License.

   8. Limitation of Liability. In no event and under no legal theory,
      whether in tort (including negligence), contract, or otherwise,
      unless required by applicable law (such as deliberate and grossly
      negligent acts) or agreed to in writing, shall any Contributor be
      liable to You for damages, including any direct, indirect, special,
      incidental, or consequential damages of any character arising as a
      result of this License or out of the use or inability to use the
      Work (including but not limited to damages for loss of goodwill,
      work stoppage, computer failure or malfunction, or any and all
      other commercial damages or losses), even if such Contributor
      has been advised of the possibility of such damages.

   9. Accepting Warranty or Additional Liability. While redistributing
      the Work or Derivative Works thereof, You may choose to offer,
      and charge a fee for, acceptance of support, warranty, indemnity,
      or other liability obligations and/or rights consistent with this
      License. However, in accepting such obligations, You may act only
      on Your own behalf and on Your sole responsibility, not on behalf
      of any other Contributor, and only if You agree to indemnify,
      defend, and hold each Contributor harmless for any liability
      incurred by, or claims asserted against, such Contributor by reason
      of your accepting any such warranty or additional liability.

   END OF TERMS AND CONDITIONS

   APPENDIX: How to apply the Apache License to your work.

      To apply the Apache License to your work, attach the following
      boilerplate notice, with the fields enclosed by brackets "[]"
      replaced with your own identifying information. (Don't include
      the brackets!)  The text should be enclosed in the appropriate
      comment syntax for the file format. We also recommend that a
      file or class name and description of purpose be included on the
      same "printed page" as the copyright notice for easier
      identification within third-party archives.

   Copyright [yyyy] [name of copyright owner]

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
