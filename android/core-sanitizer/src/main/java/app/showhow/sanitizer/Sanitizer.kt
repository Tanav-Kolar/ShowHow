package app.showhow.sanitizer

import app.showhow.ScreenSnapshot
import app.showhow.UiElement
import kotlinx.serialization.json.Json

/**
 * Pure-Kotlin on-device screen sanitizer.
 *
 * Accepted limitation (DEC-016): rule-based name detection cannot reliably spot a person's name
 * displayed outside [AppLists.PERSONAL_CONTENT_PACKAGES].
 */
object Sanitizer {
    private const val MAX_LABEL_LENGTH = 40

    private val urlRegex = Regex("""(?i)\b(?:https?://|www\.)\S+""")
    // Matches standard emails AND Indian UPI handles (e.g. rahul@okhdfcbank, 9876543210@ybl).
    private val emailOrUpiRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+""")
    // Matches +91-style Indian phone numbers before the generic 4+ digit rule.
    private val indiaPhoneRegex = Regex("""\+91[\s-]?\d(?:[\s-]?\d){7,}""")
    // Matches any run of 4 or more digits, with optional spaces or dashes between them.
    private val digitsRegex = Regex("""\d(?:[\s-]?\d){3,}""")
    private val whitespaceRegex = Regex("""\s+""")

    // Exact static UI-chrome labels that sit inside scrollable lists in personal apps (e.g. WhatsApp's
    // RecyclerView search header). Matched strictly by exact normalized string so typed text is never exposed.
    private val SAFE_STATIC_CHROME_LABELS = setOf(
        "search",
        "search...",
        "search…",
        "ask meta ai or search",
        "search or ask meta ai",
        "search chats",
        "search messages",
        "search contacts",
        "search in mail",
        "खोजें",
    )

    private val json = Json { encodeDefaults = true; prettyPrint = false; explicitNulls = false }
    private val prettyJson = Json { encodeDefaults = true; prettyPrint = true; explicitNulls = false }

    fun toJson(payload: SanitizedScreen): String =
        json.encodeToString(SanitizedScreen.serializer(), payload)

    fun toPrettyJson(payload: SanitizedScreen): String =
        prettyJson.encodeToString(SanitizedScreen.serializer(), payload)

    /** Masks digits, phone numbers, emails, UPI handles, and URLs in user-typed text without truncating. */
    fun maskUserText(raw: String): String = maskLabelWithAudit(raw).masked

    fun sanitize(
        screen: ScreenSnapshot,
        blockedPackages: Set<String> = AppLists.BLOCKED_PACKAGES,
        personalContentPackages: Set<String> = AppLists.PERSONAL_CONTENT_PACKAGES,
        blockedScreens: List<ScreenBlock> = AppLists.BLOCKED_SCREENS,
    ): SanitizeResult = sanitizeWithAudit(
        screen = screen,
        blockedPackages = blockedPackages,
        personalContentPackages = personalContentPackages,
        blockedScreens = blockedScreens,
    ).result

    fun sanitizeWithAudit(
        screen: ScreenSnapshot,
        blockedPackages: Set<String> = AppLists.BLOCKED_PACKAGES,
        personalContentPackages: Set<String> = AppLists.PERSONAL_CONTENT_PACKAGES,
        blockedScreens: List<ScreenBlock> = AppLists.BLOCKED_SCREENS,
    ): AuditedResult {
        // 1. App- and screen-level blocklist check: produce nothing else.
        val blockReason = AppLists.blockReason(screen, blockedPackages, blockedScreens)
        if (blockReason != null) {
            val blockRule = if (blockReason == "blocked_package") Rule.BLOCKED_APP else Rule.BLOCKED_SCREEN
            val audit = screen.elements.map { el ->
                AuditEntry(
                    elementId = el.id,
                    rawText = el.text,
                    rawDesc = el.desc,
                    role = deriveRole(el.className, insideScrollable = false),
                    outcome = Outcome.DROPPED,
                    rules = buildList {
                        add(blockRule)
                        if (screen.truncated && el.id == screen.elements.lastOrNull()?.id) add(Rule.CAP_TRUNCATED)
                    },
                    sentLabel = null,
                    n = null,
                    bounds = el.bounds,
                )
            }
            return AuditedResult(SanitizeResult.Blocked(blockReason), audit)
        }

        val byId = screen.elements.associateBy { it.id }
        val childrenByParent = screen.elements
            .filter { it.parentId != null }
            .groupBy { it.parentId!! }

        // 2 & 3. Keep visible clickable elements AND visible sliders (SeekBar/Slider often report clickable=false);
        // drop password nodes and wrappers around password nodes.
        val dropReasonsById = HashMap<Int, List<Rule>>(screen.elements.size)
        val actionable = ArrayList<UiElement>(screen.elements.size)
        for (el in screen.elements) {
            val isSlider = isSliderClass(el.className)
            val dropRules = buildList {
                if (el.password) add(Rule.PASSWORD)
                if (!el.password && hasPasswordDescendant(el.id, childrenByParent)) add(Rule.PASSWORD_WRAPPER)
                if (!el.visible) add(Rule.INVISIBLE)
                if (!el.clickable && !isSlider) add(Rule.NOT_ACTIONABLE)
            }
            if (dropRules.isEmpty()) {
                actionable.add(el)
            } else {
                dropReasonsById[el.id] = dropRules
            }
        }

        // 4. Sort in reading order (top-to-bottom, then left-to-right) so n, <ITEM_k>, and <TEXT_n> are deterministic.
        val sorted = actionable.sortedWith(
            compareBy<UiElement>({ it.bounds.top }, { it.bounds.left }, { it.id }),
        )

        val isPersonalApp = screen.packageName in personalContentPackages
        val sanitizedElements = ArrayList<SanitizedElement>(sorted.size)
        val localMap = LinkedHashMap<Int, Int>(sorted.size)
        val keptAuditById = HashMap<Int, AuditEntry>(sorted.size)
        var itemCounter = 0

        sorted.forEachIndexed { index, el ->
            val n = index + 1
            val insideScrollable = hasScrollableAncestor(el, byId)
            val role = deriveRole(el.className, insideScrollable)

            val label: String
            val outcome: Outcome
            val rules: List<Rule>
            val spans: List<IntRange>

            val rawLabel = extractLabel(el, childrenByParent)
            val isSafeChrome = rawLabel.trim().lowercase() in SAFE_STATIC_CHROME_LABELS
            val viewIdLower = el.viewId?.lowercase().orEmpty()
            val isPersonalHeader = isPersonalApp && (
                "conversation_contact" in viewIdLower ||
                    "contact_name" in viewIdLower ||
                    "recipient" in viewIdLower ||
                    "chat_title" in viewIdLower
                )
            if (isPersonalApp && (insideScrollable || isPersonalHeader) && !isSafeChrome) {
                itemCounter++
                label = "<ITEM_$itemCounter>"
                outcome = Outcome.MASKED
                rules = listOf(Rule.PERSONAL_ITEM)
                spans = if (rawLabel.isNotEmpty()) listOf(0 until rawLabel.length) else emptyList()
            } else {
                val maskResult = maskLabelWithAudit(rawLabel)
                if (maskResult.masked.length > MAX_LABEL_LENGTH) {
                    label = "<TEXT_$n>"
                    outcome = Outcome.MASKED
                    rules = maskResult.rules + Rule.LONG_TEXT
                    spans = if (rawLabel.isNotEmpty()) listOf(0 until rawLabel.length) else emptyList()
                } else {
                    label = maskResult.masked
                    rules = maskResult.rules
                    outcome = if (rules.isEmpty()) Outcome.KEPT else Outcome.MASKED
                    spans = maskResult.spans
                }
            }

            val checkedState = extractChecked(el, childrenByParent)
            val effectiveRole = if (checkedState != null && role == "list_item") "switch" else role
            sanitizedElements.add(
                SanitizedElement(
                    n = n,
                    role = effectiveRole,
                    label = label,
                    checked = checkedState,
                ),
            )
            localMap[n] = el.id
            keptAuditById[el.id] = AuditEntry(
                elementId = el.id,
                rawText = el.text,
                rawDesc = el.desc,
                role = role,
                outcome = outcome,
                rules = rules,
                sentLabel = label,
                n = n,
                maskedSpans = spans,
                bounds = el.bounds,
            )
        }

        val lastElementId = screen.elements.lastOrNull()?.id
        val audit = screen.elements.map { el ->
            val base = keptAuditById[el.id] ?: AuditEntry(
                elementId = el.id,
                rawText = el.text,
                rawDesc = el.desc,
                role = deriveRole(el.className, hasScrollableAncestor(el, byId)),
                outcome = Outcome.DROPPED,
                rules = dropReasonsById[el.id].orEmpty(),
                sentLabel = null,
                n = null,
                bounds = el.bounds,
            )
            if (screen.truncated && el.id == lastElementId) {
                base.copy(rules = base.rules + Rule.CAP_TRUNCATED)
            } else {
                base
            }
        }

        return AuditedResult(
            result = SanitizeResult.Ok(
                payload = SanitizedScreen(
                    app = screen.packageName,
                    elements = sanitizedElements,
                    truncated = screen.truncated,
                ),
                localMap = localMap,
            ),
            audit = audit,
        )
    }

    private fun hasPasswordDescendant(rootId: Int, childrenByParent: Map<Int, List<UiElement>>): Boolean {
        val stack = ArrayDeque<UiElement>()
        childrenByParent[rootId]?.let { stack.addAll(it) }
        while (stack.isNotEmpty()) {
            val current = stack.removeFirst()
            if (current.password) return true
            childrenByParent[current.id]?.let { stack.addAll(it) }
        }
        return false
    }

    private fun hasScrollableAncestor(el: UiElement, byId: Map<Int, UiElement>): Boolean {
        var parentId = el.parentId
        var hops = 0
        while (parentId != null && hops < 50) {
            val parent = byId[parentId] ?: return false
            if (parent.scrollable) return true
            parentId = parent.parentId
            hops++
        }
        return false
    }

    private fun extractLabel(el: UiElement, childrenByParent: Map<Int, List<UiElement>>): String {
        val ownText = el.text?.trim().orEmpty()
        if (ownText.isNotEmpty()) return ownText
        val ownDesc = el.desc?.trim().orEmpty()
        if (ownDesc.isNotEmpty()) return ownDesc

        // Depth-first search for first non-empty text or desc among descendants.
        fun walk(id: Int): String? {
            val children = childrenByParent[id] ?: return null
            for (child in children) {
                if (child.password) continue
                val t = child.text?.trim().orEmpty()
                if (t.isNotEmpty()) return t
                val d = child.desc?.trim().orEmpty()
                if (d.isNotEmpty()) return d
                val nested = walk(child.id)
                if (nested != null) return nested
            }
            return null
        }

        return walk(el.id).orEmpty()
    }

    /** Extracts toggle/checkbox ON/OFF state from the element itself or a checkable child (e.g. Settings Switch row). */
    private fun extractChecked(el: UiElement, childrenByParent: Map<Int, List<UiElement>>): Boolean? {
        if (el.checked != null) return el.checked
        fun walk(id: Int): Boolean? {
            val children = childrenByParent[id] ?: return null
            for (child in children) {
                if (child.password) continue
                if (child.checked != null) return child.checked
                val nested = walk(child.id)
                if (nested != null) return nested
            }
            return null
        }
        return walk(el.id)
    }

    private data class MaskResult(
        val masked: String,
        val rules: List<Rule>,
        val spans: List<IntRange>,
    )

    private fun maskLabelWithAudit(raw: String): MaskResult {
        if (raw.isEmpty()) return MaskResult("", emptyList(), emptyList())
        val rules = ArrayList<Rule>(4)
        val spans = ArrayList<IntRange>(4)

        fun collectSpans(regex: Regex, rule: Rule, current: String, replacement: String): String {
            var matched = false
            val next = regex.replace(current) {
                matched = true
                replacement
            }
            if (matched) {
                rules.add(rule)
                for (m in regex.findAll(raw)) {
                    val r = m.range
                    if (spans.none { existing -> r.first <= existing.last && r.last >= existing.first }) {
                        spans.add(r)
                    }
                }
            }
            return next
        }

        var s = raw
        s = collectSpans(urlRegex, Rule.URL, s, "<URL>")
        s = collectSpans(emailOrUpiRegex, Rule.EMAIL_OR_UPI, s, "<EMAIL>")
        s = collectSpans(indiaPhoneRegex, Rule.PHONE, s, "<NUMBER>")
        s = collectSpans(digitsRegex, Rule.DIGITS, s, "<NUMBER>")
        val normalized = whitespaceRegex.replace(s.trim(), " ")
        return MaskResult(
            masked = normalized,
            rules = rules,
            spans = spans.sortedBy { it.first },
        )
    }

    private fun isSliderClass(className: String): Boolean {
        val simple = className.substringAfterLast('.').lowercase()
        return "seekbar" in simple || "slider" in simple
    }

    private fun deriveRole(className: String, insideScrollable: Boolean): String {
        val simple = className.substringAfterLast('.').lowercase()
        return when {
            "edittext" in simple || "autocomplete" in simple -> "text_field"
            "seekbar" in simple || "slider" in simple -> "slider"
            "checkbox" in simple || "checkedtextview" in simple -> "checkbox"
            "switch" in simple || "togglebutton" in simple -> "switch"
            "tab" in simple -> "tab"
            "imagebutton" in simple || "button" in simple -> "button"
            "imageview" in simple -> "image"
            insideScrollable -> "list_item"
            else -> "other"
        }
    }
}
