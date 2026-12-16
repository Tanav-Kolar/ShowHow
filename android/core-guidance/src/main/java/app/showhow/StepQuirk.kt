package app.showhow

/**
 * Isolated app- or widget-specific heuristic plugged into [PlannerSource] so
 * OEM/picker workarounds stay decoupled from core LLM planning, caching, and retries.
 */
interface StepQuirk {
    fun onSnapshot(screen: ScreenSnapshot): StepDecision? = null
    fun onInteraction(screen: ScreenSnapshot, interaction: UiInteraction): StepDecision? = null
    fun onTargetShown(screen: ScreenSnapshot, targetElement: UiElement?) {}
    fun isAuxiliaryPackage(packageName: String): Boolean = false
    fun reset() {}
}

/**
 * Completes deterministically once the user drags a pointed SeekBar / Slider
 * without making an extra LLM call.
 */
class SliderCompletionQuirk : StepQuirk {
    private var activePkg: String? = null
    private var activeBounds: Rect4? = null
    private var initialPercent: Int? = null
    private var initialText: String? = null

    override fun onSnapshot(screen: ScreenSnapshot): StepDecision? {
        val bounds = activeBounds ?: return null
        if (screen.packageName != activePkg) {
            reset()
            return null
        }
        val slider = screen.elements.firstOrNull { el ->
            val simple = el.className.substringAfterLast('.').lowercase()
            ("seekbar" in simple || "slider" in simple) && el.bounds == bounds
        } ?: return null

        val initPct = initialPercent
        val curPct = slider.rangePercent
        if (initPct != null && curPct != null && kotlin.math.abs(curPct - initPct) >= 3) {
            reset()
            return StepDecision.Done
        }
        val curText = "${slider.text.orEmpty()}|${slider.desc.orEmpty()}"
        val initText = initialText
        if (initText != null && curText != initText) {
            reset()
            return StepDecision.Done
        }
        return null
    }

    override fun onInteraction(screen: ScreenSnapshot, interaction: UiInteraction): StepDecision? {
        val bounds = activeBounds ?: return null
        val simple = interaction.className.substringAfterLast('.').lowercase()
        val isSlider = "seekbar" in simple || "slider" in simple ||
            (!interaction.bounds.isEmpty && bounds.contains(interaction.bounds))
        if (isSlider) {
            reset()
            return StepDecision.Done
        }
        return null
    }

    override fun onTargetShown(screen: ScreenSnapshot, targetElement: UiElement?) {
        val simple = targetElement?.className?.substringAfterLast('.')?.lowercase().orEmpty()
        if (targetElement != null && ("seekbar" in simple || "slider" in simple)) {
            activePkg = screen.packageName
            activeBounds = targetElement.bounds
            initialPercent = targetElement.rangePercent
            initialText = "${targetElement.text.orEmpty()}|${targetElement.desc.orEmpty()}"
        } else {
            reset()
        }
    }

    override fun reset() {
        activePkg = null
        activeBounds = null
        initialPercent = null
        initialText = null
    }
}

/**
 * Deterministic handoff across Android's sandboxed Photo Picker and WhatsApp's in-app gallery
 * (which hides picker UI or pushes `send_media_btn` past sanitizer element caps).
 */
class WhatsappPhotoPickerQuirk : StepQuirk {
    private var lastShownWasGallery = false
    private var awaitingMediaSelection = false
    private var awaitingSendTap = false

    override fun onSnapshot(screen: ScreenSnapshot): StepDecision? {
        if (lastShownWasGallery && !hasGalleryButton(screen)) {
            lastShownWasGallery = false
            if (isMediaContext(screen.packageName)) {
                awaitingMediaSelection = true
                awaitingSendTap = false
            }
        }

        val isInAppWhatsappGallery = screen.packageName == "com.whatsapp" && screen.elements.any { el ->
            el.visible && (
                el.viewId == "com.whatsapp:id/gallery_spinner" ||
                    el.viewId == "com.whatsapp:id/hd_control_btn" ||
                    el.viewId == "com.whatsapp:id/media_item_view" ||
                    el.viewId == "com.whatsapp:id/send_media_btn"
                )
        }
        if (isInAppWhatsappGallery) {
            awaitingMediaSelection = true
        }

        if (!awaitingMediaSelection) return null

        if (!isMediaContext(screen.packageName)) {
            reset()
            return null
        }

        val sendEl = findVisibleSendButton(screen)
        if (sendEl != null) {
            awaitingSendTap = true
            return StepDecision.Show(
                stepId = "planner-send",
                targetElementId = sendEl.id,
                hint = SEND_PHOTO_HINT,
                isLast = true,
            )
        }
        if (awaitingSendTap) {
            reset()
            return StepDecision.Done
        }
        return StepDecision.NotFound(
            stepId = "planner-pick-photo",
            hint = PICK_PHOTO_HINT,
            canScroll = false,
            preserveRing = false,
        )
    }

    override fun onInteraction(screen: ScreenSnapshot, interaction: UiInteraction): StepDecision? {
        if (awaitingSendTap && isSendInteraction(interaction)) {
            reset()
            return StepDecision.Done
        }
        if (screen.packageName == "com.whatsapp" && isGalleryInteraction(interaction)) {
            awaitingMediaSelection = true
            awaitingSendTap = false
            return StepDecision.NotFound(
                stepId = "planner-pick-photo",
                hint = PICK_PHOTO_HINT,
                canScroll = false,
                preserveRing = false,
            )
        }
        return null
    }

    override fun onTargetShown(screen: ScreenSnapshot, targetElement: UiElement?) {
        lastShownWasGallery = screen.packageName == "com.whatsapp" && targetElement != null && (
            targetElement.viewId == "com.whatsapp:id/pickfiletype_gallery_holder" ||
                targetElement.desc?.trim().equals("Gallery", ignoreCase = true) ||
                targetElement.text?.trim().equals("Gallery", ignoreCase = true)
            )
    }

    override fun isAuxiliaryPackage(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return "media" in lower || "gallery" in lower || "photos" in lower
    }

    override fun reset() {
        lastShownWasGallery = false
        awaitingMediaSelection = false
        awaitingSendTap = false
    }

    private fun isMediaContext(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return packageName == "com.whatsapp" || "media" in lower || "gallery" in lower || "photos" in lower
    }

    private fun hasGalleryButton(screen: ScreenSnapshot): Boolean =
        screen.elements.any { el ->
            el.visible && (
                el.viewId == "com.whatsapp:id/pickfiletype_gallery_holder" ||
                    el.desc?.trim().equals("Gallery", ignoreCase = true) ||
                    el.text?.trim().equals("Gallery", ignoreCase = true)
                )
        }

    private fun findVisibleSendButton(screen: ScreenSnapshot): UiElement? {
        val isPicker = "media" in screen.packageName.lowercase() || "gallery" in screen.packageName.lowercase()
        return screen.elements.firstOrNull { el ->
            if (!el.visible || !el.clickable) return@firstOrNull false
            val vid = el.viewId?.lowercase().orEmpty()
            val desc = el.desc?.trim().orEmpty()
            val text = el.text?.trim().orEmpty()
            val matchesSend = vid.endsWith(":id/send") ||
                "send_media_btn" in vid ||
                "send_btn" in vid ||
                "media_send" in vid ||
                desc.equals("Send", ignoreCase = true) ||
                desc.startsWith("Send ", ignoreCase = true) ||
                text.equals("Send", ignoreCase = true) ||
                text.startsWith("Send ", ignoreCase = true)
            val matchesPickerConfirm = isPicker && (
                desc.equals("Done", ignoreCase = true) ||
                    text.equals("Done", ignoreCase = true) ||
                    desc.equals("Add", ignoreCase = true) ||
                    desc.startsWith("Add ", ignoreCase = true) ||
                    text.equals("Add", ignoreCase = true) ||
                    text.startsWith("Add ", ignoreCase = true)
                )
            matchesSend || matchesPickerConfirm
        }
    }

    private fun isGalleryInteraction(interaction: UiInteraction): Boolean =
        interaction.viewId == "com.whatsapp:id/pickfiletype_gallery_holder" ||
            interaction.desc?.trim().equals("Gallery", ignoreCase = true) ||
            interaction.text?.trim().equals("Gallery", ignoreCase = true)

    private fun isSendInteraction(interaction: UiInteraction): Boolean {
        val vid = interaction.viewId?.lowercase().orEmpty()
        val desc = interaction.desc?.trim().orEmpty()
        val text = interaction.text?.trim().orEmpty()
        return vid.endsWith(":id/send") ||
            "send_media_btn" in vid ||
            "send_btn" in vid ||
            "media_send" in vid ||
            desc.equals("Send", ignoreCase = true) ||
            desc.startsWith("Send ", ignoreCase = true) ||
            text.equals("Send", ignoreCase = true) ||
            text.startsWith("Send ", ignoreCase = true)
    }

    companion object {
        val PICK_PHOTO_HINT = Hint(
            hi = "जो फ़ोटो भेजनी है उस पर दबाएँ",
            en = "Tap the photo you want to send",
            mr = "पाठवायचा फोटो निवडा",
            ta = "அனுப்ப வேண்டிய புகைப்படத்தைத் தட்டவும்",
            te = "పంపాల్సిన ఫోటోపై నొక్కండి",
            kn = "ಕಳುಹಿಸಬೇಕಾದ ಫೋಟೋವನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ",
            ml = "അയക്കേണ്ട ഫോട്ടോ ടാപ്പ് ചെയ്യുക",
            bn = "যে ছবিটি পাঠাতে চান সেটিতে ট্যাপ করুন",
            gu = "મોકલવાનો ફોટો પસંદ કરો",
            pa = "ਭੇਜਣ ਵਾਲੀ ਫ਼ੋਟੋ 'ਤੇ ਟੈਪ ਕਰੋ",
            or = "ପଠାଇବାକୁ ଥିବା ଫଟୋ ଉପରେ ଟ୍ୟାପ୍ କରନ୍ତୁ",
        )

        val SEND_PHOTO_HINT = Hint(
            hi = "फ़ोटो भेजने के लिए हरे Send बटन पर दबाएँ",
            en = "Tap the green Send button to send the photo",
            mr = "फोटो पाठवण्यासाठी हिरव्या Send बटणावर टॅप करा",
            ta = "புகைப்படத்தை அனுப்ப பச்சை Send பொத்தானைத் தட்டவும்",
            te = "ఫోటో పంపడానికి ఆకుపచ్చ Send బటన్ నొక్కండి",
            kn = "ಫೋಟೋ ಕಳುಹಿಸಲು ಹಸಿರು Send ಬટನ್ ಟ್ಯಾಪ್ ಮಾಡಿ",
            ml = "ഫോട്ടോ അയക്കാൻ പച്ച Send ബട്ടൺ ടാപ്പ് ചെയ്യുക",
            bn = "ছবিটি পাঠাতে সবুজ Send বোতামে ট্যাপ করুন",
            gu = "ફોટો મોકલવા માટે લીલા Send બટન પર ટૅપ કરો",
            pa = "ਫ਼ੋਟੋ ਭੇਜਣ ਲਈ ਹਰੇ Send ਬਟਨ 'ਤੇ ਟੈਪ ਕਰੋ",
            or = "ଫଟୋ ପଠାଇବାକୁ ସବୁଜ Send ବଟନ୍ ଟ୍ୟାପ୍ କରନ୍ତୁ",
        )
    }
}
