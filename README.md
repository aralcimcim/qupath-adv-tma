# Advanced TMA for QuPath

Review a tissue microarray (TMA) slide, check tissue coverage and correct missing flags in one control panel. Every core keeps its original position, name, case ID and measurements.

## Install on Ubuntu

Use the [QuPath desktop application](https://qupath.github.io/) version 0.7.x. The extension runs inside QuPath without Python, scripts or a separate JDK.

1. Open QuPath.
2. Select **Extensions → Manage extensions**.
3. Select **Manage extension catalogs**.
4. Paste the catalog URL below and click **Add**. Return to the extension manager.

   ```text
   https://github.com/aralcimcim/qupath-adv-tma
   ```

5. Expand **Aral Cimcim extensions** and find **Advanced TMA**.
6. Click **+** beside Advanced TMA, select **v0.1.0** and click **Install**. Choose a QuPath user directory if prompted.

Open **Extensions → Advanced TMA → Control Panel**. If the command is missing, restart QuPath. Remove any older manually installed copy before using the catalog.

## Review a slide

1. Open a brightfield H&E slide with a TMA grid. For a clean slide, **Detect cores…** and **Specify grid…** open QuPath’s native dialogs. Check the diameter, row and column labels against your array map. Existing grids and nonempty hierarchies are protected from replacement.
2. Click **Run QC**. For an untyped RGB image, confirm the H&E assumption only when appropriate. QC reads every position, including those marked missing. **Cancel** retains a valid previous run.
3. Turn on **Needs review only**. **Previous issue** and **Next issue** follow the visible positions in physical grid order. Double-click a row or press Enter to centre the viewer at its current zoom. Select a row to inspect measurements and all reasons.
4. Toggle **Show QC overlay** to compare the suggestions with the original tissue. **Dismiss issue** and **Restore dismissed** affect the current review session only.
5. Select one or more rows and use **Mark missing** or **Mark present**. Review the proposed flags, then **Discard changes** or confirm **Apply changes**. Use QuPath’s **File → Save** to persist applied edits. **Measurements** and **Grid view** show the applied state.

### Reading QC results

| Badge | Default interpretation |
| --- | --- |
| Grey | Limited or unavailable measurement |
| Purple | Substantial tissue in a position marked missing, including a proposed flag |
| Red | Very little tissue, below 5% |
| Orange | Tissue-centroid offset above 20% of core diameter |
| Yellow | Low tissue from 5% to below 30%, or partial tissue from 30% to below 60% |

The first matching colour takes priority. Coverage of at least 60% is substantial. Expand **Experimental QC thresholds (%)** to adjust the rules without rereading pixels. QC and dismissals are temporary. Switching images or changing grid geometry clears the evidence.

**Research use.** Coverage estimates the fraction of samples inside the ROI with H&E-like colour. The mask uses brightness and colour spread with small-component removal. Pale tissue, marks and slide graphics can bias the estimate. A fragment can shift the centroid. A blank circle cannot establish whether a sample was intended. QC never moves cores or changes flags automatically.

<details>
<summary>Alternative Ubuntu command-line installation</summary>

Use one installation method. Close QuPath and set `QP_USER_DIR` to the user directory configured in QuPath preferences. Download the [v0.1.0 release](https://github.com/aralcimcim/qupath-adv-tma/releases/tag/v0.1.0) with `curl`, then reopen QuPath.

```bash
QP_USER_DIR="$HOME/QuPath"  # Change to your configured QuPath user directory
mkdir -p "$QP_USER_DIR/extensions"
curl -fL \
  https://github.com/aralcimcim/qupath-adv-tma/releases/download/v0.1.0/qupath-adv-tma-0.1.0.jar \
  -o "$QP_USER_DIR/extensions/qupath-adv-tma-0.1.0.part" && \
  mv "$QP_USER_DIR/extensions/qupath-adv-tma-0.1.0.part" "$QP_USER_DIR/extensions/qupath-adv-tma-0.1.0.jar"
```

</details>

<details>
<summary>Build and test from source</summary>

Use JDK 25 with `JAVA_HOME` set to the JDK directory. From the repository root run `./gradlew clean build`. This runs the headless tests and creates `build/libs/qupath-adv-tma-0.1.0.jar`. QuPath supplies the runtime libraries.

The build uses the [QuPath extension template](https://github.com/qupath/qupath-extension-template). GitHub Actions checks pull requests and pushes to main. To release, update the version in `build.gradle.kts` and put the new release first in `catalog.json`. After the main build passes, push the matching version tag. The tag workflow rebuilds, runs the tests, verifies the catalog link and publishes the plain JAR.

</details>
