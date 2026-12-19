# Advanced TMA for QuPath

Review a tissue microarray (TMA) slide, check tissue coverage and correct missing flags in one control panel

## Installation on Ubuntu

Use the [QuPath desktop application](https://qupath.github.io/) version 0.7.x. The extension runs inside QuPath without Python, scripts or a separate JDK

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
5. Select one or more rows and use **Mark missing** or **Mark present**. Review the proposed flags, then **Discard changes** or confirm **Apply changes**. Use QuPath’s **File → Save** to persist applied edits. **Measurements** and **Grid view** show the applied state

### QC results

| Color | Default interpretation |
| --- | --- |
| Grey | Limited or unavailable measurement |
| Purple | Substantial tissue in a position marked missing, including a proposed flag |
| Red | Very little tissue, below 5% |
| Orange | Tissue-centroid offset above 20% of core diameter |
| Yellow | Low tissue from 5% to below 30%, or partial tissue from 30% to below 60% |
