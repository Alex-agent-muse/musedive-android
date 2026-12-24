// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.link

/** The Markdown `device.guide` answer: how Muse sees and operates this phone. */
object DeviceGuide {
    val text: String = """
        # MuseDive Android Controller

        This gadget is the MuseDive app (MuseDive for Android) running directly on the user's Android phone. It reads the screen through Android's accessibility service (texts and their positions, plus a screenshot when asked) and operates any app directly with taps, swipes, text entry and the system Back, Home and Recents actions. No extra hardware is involved.

        ## How to operate any app (Observe -> Act -> Verify)

        1. **Observe:** `phone.tap`, `phone.key`, `phone.swipe`, `phone.back`, `phone.open`, `phone.home`, `phone.type` and `phone.run` return the screen `texts` after waiting for the screen to settle, plus `settled` and, when known, `screen_changed`. A quiet screen alone does not prove success. For a fresh read prefer `phone.observe`: it returns elements (`id`, text, role, centre, clickable/scrollable flags) and a `fingerprint`, never an image. An element keeps its `id` from report to report. Pass the last fingerprint as `since` and an unchanged screen answers `changed=false` with no elements, a changed one only a diff by id: `added` and `changed_elements` (full entries), `removed` (ids), `scrolled` (`dy` and the `ids` whose y shifts by it), `moved` (id with its new x, y, w, h). Tap an element by its `x, y` or by `element_id` plus the `fingerprint` of the last report that listed ids; if the screen changed since that report the tap fails as stale and you observe again. Passing `since` (last fingerprint) to tap/swipe/key/open returns the same diff (or the full `elements`) instead of `texts`; `phone.screen` and results without `since` carry `texts` without ids, so their fingerprint cannot be used with `element_id`. The status bar and clock-like texts are left out of the fingerprint.
        2. **Open an app:** Call `phone.open` with the app name (or its package name) and inspect the returned texts.
        3. **Tap anything:**
           - Tap a `label` or a text's `x, y` (its centre) from the latest texts. Omit `wait_s` to wait until the screen settles (recommended).
           - For icons without text, look at the screenshot from `phone.screen` / `camera.capture` and call `phone.tap` with `(x, y)` in dp.
        4. **Type Japanese, English, or emoji:** Use `phone.type` with x,y or label (optional index) to tap the field first. Add enter=true to press Enter in the same call. committed=true means the field reads back the text. If Enter failed after committed=true, do not type the text again.
        5. **Verify the result:** The last action's texts usually suffice. Request an image with `phone.screen` or `camera.capture` only when you need to see icons or images.

        ## Notes
        - Coordinates are dp (density-independent pixels) with origin `(0, 0)` at the top-left of the whole screen, status bar included (typically about `411 x 914`).
        - Text entries may carry `editable`, `focused`, `checked`, `selected`, `hint` (a field's placeholder) and `password` (a password field: its content is never read, but you may type into it when the user asks).
        - The phone must be unlocked; MuseDive cannot operate the lock screen.
        - Commands need MuseDive's accessibility service to be on. Call `device.health` if an action reports not ready. The owner can pause MuseDive or block apps; such commands fail with a message saying so.
        - Never assume a previous screen layout is still open; apps reopen wherever they were left.
    """.trimIndent()
}
