package com.example.gripai

import org.json.JSONArray
import org.json.JSONObject

/**
 * 100% Gemini-independent, on-device context-aware behavioral provider.
 * Reads live BehavioralIntelligenceEngine guidance (constructive disagreement, restraint,
 * schedule overload, budget drift) so GRIP operates intelligently across all 7 endpoints
 * even when completely offline or strictly isolated from Gemini.
 */
class LocalOfflineBehavioralProvider : ModelProvider {
    override val providerId: String = "offline"

    override suspend fun generateStructuredJson(
        task: GripAiTaskSchema,
        systemPrompt: String,
        userPrompt: String
    ): StructuredModelResult {
        val isArabic = detectArabic(userPrompt)
        val payload = when (task) {
            GripAiTaskSchema.AGENT -> buildAgentResponse(systemPrompt, userPrompt, isArabic)
            GripAiTaskSchema.CHUNK_TASK -> buildChunkResponse(userPrompt, isArabic)
            GripAiTaskSchema.LIFE_RESET -> buildLifeResetResponse(userPrompt, isArabic)
            GripAiTaskSchema.MIRROR_ANALYSIS -> buildMirrorResponse(userPrompt, isArabic)
            GripAiTaskSchema.VERIFY_RECALL -> buildRecallResponse(userPrompt, isArabic)
            GripAiTaskSchema.DISTILL_MEMORY -> buildDistillMemoryResponse(userPrompt, isArabic)
            GripAiTaskSchema.SYNTHESIZE_CONSCIOUSNESS -> buildSynthesizeResponse(isArabic)
        }
        return StructuredModelResult(
            data = payload,
            engineUsed = "offline",
            modelId = "grip-local-behavioral-v2"
        )
    }

    private fun detectArabic(text: String): Boolean {
        val msgSection = text.substringAfter("User message:", text)
        return msgSection.any { it in '\u0600'..'\u06FF' } || "Language preference: ar" in text || "Language: Arabic" in text
    }

    private fun extractUserMessage(userPrompt: String): String {
        val marker = "User message: \"\"\""
        val start = userPrompt.indexOf(marker)
        if (start < 0) return userPrompt.take(300).trim()
        val after = userPrompt.substring(start + marker.length)
        return after.substringBefore("\"\"\"").trim()
    }

    private fun buildAgentResponse(systemPrompt: String, userPrompt: String, isArabic: Boolean): JSONObject {
        val msg = extractUserMessage(userPrompt)
        val lower = msg.lowercase()
        val tasks = JSONArray()
        val blocks = JSONArray()
        val intentions = JSONArray()

        val restraintMode = "restraint=true" in systemPrompt
        val disagreementActive = "CONSTRUCTIVE DISAGREEMENT ACTIVE" in systemPrompt
        val budgetPressure = "calm_budget_reality_check" in systemPrompt
        val scheduleDecompression = "propose_schedule_decompression" in systemPrompt

        // Extract explicit time block if 24h HH:MM is present and not in restraint mode
        val timeMatch = Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b").find(msg)
        if (!restraintMode && timeMatch != null) {
            val hh = timeMatch.groupValues[1].padStart(2, '0')
            val mm = timeMatch.groupValues[2]
            blocks.put(
                JSONObject().apply {
                    put("title", msg.take(60))
                    put("startTime", "$hh:$mm")
                    put("durationMin", 45)
                    put("category", if (listOf("محاضرة", "lecture", "class").any { it in lower }) "lecture" else "study")
                    put("isFirstLecture", false)
                    put("prepMinutesBefore", 10)
                }
            )
        }

        // Extract actionable task only when user explicitly states an action intent
        val actionCues = listOf("ذاكر", "لازم", "عايز اعمل", "عندي", "مهمة", "اسلم", "اخلص", "study", "finish", "prepare", "submit", "need to", "have to")
        val ideaCues = listOf("فكرة", "نفسي", "بعدين", "someday", "idea", "want to eventually")

        if (!restraintMode && ideaCues.any { it in lower }) {
            intentions.put(JSONObject().put("text", msg.take(140)))
        } else if (!restraintMode && actionCues.any { it in lower } && msg.length >= 6) {
            val microSteps = JSONArray().apply {
                put(JSONObject().put("text", if (isArabic) "افتح الملف أو الأداة المطلوبة وحدد أول نقطة فقط" else "Open the workspace and isolate the very first concrete item").put("minutes", 4))
                put(JSONObject().put("text", if (isArabic) "نفّذ أول جزء أساسي بدون البحث عن الكمال" else "Complete the first core slice without perfectionism").put("minutes", 12))
                put(JSONObject().put("text", if (isArabic) "راجع ما أنجزته وسجل الخطوة التالية بوضوح" else "Review progress and note the next clear entry point").put("minutes", 5))
            }
            tasks.put(
                JSONObject().apply {
                    put("title", msg.take(80))
                    put("subject", if (isArabic) "تنفيذ" else "Execution")
                    put("estimatedMinutes", 21)
                    put("microSteps", microSteps)
                }
            )
        }

        val spendingCue = budgetPressure || listOf("صرفت", "دفعت", "فلوس", "ميزانية", "spent", "paid", "budget").any { it in lower }
        val spendingAdvice = if (spendingCue) {
            if (isArabic) "ملاحظة هادئة: معدل الصرف قريب من حد الميزانية المخططة — راجع المتبقي قبل أي التزام إضافي أو عدّل السقف بواقعية."
            else "Calm check: spending is close to your planned ceiling — review remaining room or adjust the baseline realistically."
        } else {
            ""
        }

        val reply = when {
            disagreementActive -> if (isArabic) {
                "خليني أكون صريح معاك بهدوء: الخطة دي تبدو مضغوطة مقارنة بالوقت أو الميزانية المتاحة حالياً، وده ممكن يرفع الإجهاد بدون نتيجة مستدامة. نقترح نختار أولوية واحدة أساسية ونسيب هامش مريح — والقرار النهائي ليك."
            } else {
                "I want to be candid and calm here: this pace looks heavier than your current schedule or budget margin, which can create friction later. Let us narrow to one realistic priority with breathing room — final call is yours."
            }
            restraintMode -> if (isArabic) {
                "أهلاً بك، أنا هنا معاك بهدوء. لو حابب نرتب مهمة، نراجع جدولك، أو نبص على الميزانية قولّي بس نبدأ منين."
            } else {
                "Hey, glad you are here. Whenever you want to organize a task, check your schedule, or review spending, just say where you want to start."
            }
            scheduleDecompression -> if (isArabic) {
                "جدولك الحالي مزدحم نسبياً. بدل ما نضغط اليوم أكتر، الأفضل نثبّت أهم فترتين ونترك فواصل انتقال 10–15 دقيقة عشان التنفيذ يفضل هادئ ومستدام."
            } else {
                "Your schedule looks fairly packed right now. Keeping two core anchors with 10-15 minute transition buffers will make follow-through much easier."
            }
            tasks.length() > 0 -> if (isArabic) {
                "جهّزتلك المهمة وقسّمتها لخطوات صغيرة تبدأ بـ 4 دقائق بس عشان البداية تبقى سهلة وهادئة. لو تحب نعدّل النطاق أو نربطها بوقت محدد قولّي."
            } else {
                "I organized this into a clear task starting with a 4-minute entry step to lower initiation friction. Let me know if you want to adjust the scope or schedule."
            }
            blocks.length() > 0 -> if (isArabic) {
                "جهّزت الفترة دي لجدولك بالوقت اللي ذكرته مع هامش تحضير 10 دقائق، والقرار الأخير ليك قبل أي تعديل."
            } else {
                "I prepared a schedule block for that time with a 10-minute transition buffer — adjust or confirm it whenever you are ready."
            }
            intentions.length() > 0 -> if (isArabic) {
                "حفظت الفكرة دي في قائمة النوايا عشان ما تشغلش بالك دلوقتي وترجعلها في الوقت المناسب."
            } else {
                "Captured that idea in your intentions list so it stays safe without pulling your focus right now."
            }
            else -> if (isArabic) {
                "أنا شغال حالياً بالمحرك السلوكي المستقل (بدون Gemini). لو عندك مهمة، وقت محدد، أو مصروف عايز نرتّبه سوا اكتبه مباشرة وهنظّمه معاك بهدوء."
            } else {
                "I am running on the independent behavioral engine (no Gemini). Share any task, time block, or expense you want to structure and we will handle it calmly."
            }
        }

        return JSONObject().apply {
            put("reply", reply)
            put("mood", if (disagreementActive) "reading" else if (tasks.length() > 0 || blocks.length() > 0) "lightbulb" else "listening")
            put("spendingAdvice", spendingAdvice)
            put("tasks", tasks)
            put("calendarBlocks", blocks)
            put("intentions", intentions)
        }
    }

    private fun buildChunkResponse(userPrompt: String, isArabic: Boolean): JSONObject {
        val rawTitle = userPrompt.substringAfter("Task: \"").substringBefore("\"").ifBlank {
            if (isArabic) "جلسة تنفيذ" else "Execution Session"
        }
        val steps = JSONArray().apply {
            put(JSONObject().put("text", if (isArabic) "جهّز الأدوات وحدد الهدف المحدد من: $rawTitle" else "Set up materials and define the exact target for: $rawTitle").put("minutes", 4))
            put(JSONObject().put("text", if (isArabic) "أنجز أول جزء تأسيسي بتركيز هادئ" else "Complete the first foundational slice calmly").put("minutes", 12))
            put(JSONObject().put("text", if (isArabic) "تقدّم في الجزء الأوسط وسجّل أي عقبة ظهرت" else "Work through the core middle section and note blockers").put("minutes", 15))
            put(JSONObject().put("text", if (isArabic) "لخّص ما تم إنجازه وحدد خطوة العودة التالية" else "Summarize what is done and leave a clear resume point").put("minutes", 6))
        }
        return JSONObject().apply {
            put("suggestedTitle", rawTitle)
            put("subject", if (isArabic) "خطة تنفيذ" else "Execution")
            put("estimatedMinutes", 37)
            put("steps", steps)
        }
    }

    private fun buildLifeResetResponse(userPrompt: String, isArabic: Boolean): JSONObject {
        val currentStage = Regex("Current Stage: (\\d)").find(userPrompt)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 3) ?: 1
        val nextStage = if ("Start the 1-Day Reset" in userPrompt) 1 else (currentStage + 1).coerceAtMost(3)
        val reply = when (nextStage) {
            1 -> if (isArabic) "خلينا نبدأ بهدوء بالمرحلة الأولى: إيه النمط اليومي اللي حاسس إنه بيستنزف وقتك ومش عايز تكرره الشهر الجاي؟"
            else "Let us start calmly with Stage 1: what daily pattern drains your energy that you refuse to repeat next month?"
            2 -> if (isArabic) "واضح جداً. في المرحلة الثانية: لو بعد سنة من النهارده يومك بقى أهدأ وأكثر اتساقاً، إيه أهم هدف فعلي تحب تكون وصلتله؟"
            else "That is clear. For Stage 2: one year from now, what meaningful goal would make your daily consistency feel genuinely worthwhile?"
            else -> if (isArabic) "ممتاز. في المرحلة الثالثة: إيه مشروع واحد واقعي نركز عليه الشهر ده، وما هما خطوتان يوميتان خفيفتان تقدر تستمر عليهم؟"
            else "Grounded direction. For Stage 3: what single realistic project fits this month, and which 2 light daily levers are sustainable?"
        }
        return JSONObject().apply {
            put("reply", reply)
            put("stage", nextStage)
            put("mood", "reading")
        }
    }

    private fun buildMirrorResponse(userPrompt: String, isArabic: Boolean): JSONObject = JSONObject().apply {
        val hasMemory = "None uploaded yet" !in userPrompt
        if (isArabic) {
            put("unfairAdvantages", if (hasMemory) "وجود سجل وعي شخصي لديك يمنحك وضوحاً أسرع في اكتشاف ما يناسبك فعلياً." else "لديك وعي واضح بما تريده وقدرة على مراجعة أنماطك بهدوء بدون إنكار.")
            put("blindSpots", "قد تزداد صعوبة البدء عندما تتراكم مهام غير محددة النطاق أو فترات متداخلة في نفس اليوم.")
            put("rootIssues", "الاحتكاك غالباً ناتج عن ضغط الجدول أو غموض الخطوة الأولى وليس نقص القدرة أو الانضباط.")
            put("actionPlan", "اختر أولوية واحدة حقيقية صباحاً، اجعل بدايتها أقل من 5 دقائق، واترك هامشاً واضحاً بين الفترات.")
            put("lifeBalanceMap", "توزيع متوازن بين التنفيذ، إدارة الوقت، والوضوح المالي يقلل العبء الذهني تدريجياً.")
            put(
                "deepQuestions",
                JSONArray().apply {
                    put("أي مهمة تتكرر تأجيلاتها رغم أهميتها الحقيقية لك؟")
                    put("ما الوقت اليومي الذي تكون فيه طاقتك الذهنية في أفضل حالاتها؟")
                    put("أي التزام في جدولك الحالي يمكنك تبسيطه أو تقليله هذا الأسبوع؟")
                }
            )
        } else {
            put("unfairAdvantages", if (hasMemory) "Your structured personal memory gives you faster self-correction when friction appears." else "You actively reflect on your execution patterns and adapt constructively.")
            put("blindSpots", "Initiation friction tends to spike when loosely scoped tasks or overlapping blocks compete at once.")
            put("rootIssues", "Execution drag usually stems from unclear starting steps or overloaded schedules rather than lack of effort.")
            put("actionPlan", "Isolate one meaningful priority, define a sub-5-minute entry step, and keep buffer space between blocks.")
            put("lifeBalanceMap", "Steady coordination across execution, time boundaries, and spending clarity supports lasting independence.")
            put(
                "deepQuestions",
                JSONArray().apply {
                    put("Which recurring delay is caused by unclear scope rather than lack of time?")
                    put("When during the day do you reliably feel the lowest cognitive friction?")
                    put("Which commitment this week is unrealistic given your real available hours?")
                }
            )
        }
    }

    private fun buildRecallResponse(userPrompt: String, isArabic: Boolean): JSONObject {
        val answer = userPrompt.substringAfter("Student's Closed-Book Answer:").trim().trim('"')
        val source = userPrompt.substringAfter("Actual Reference Excerpt:").substringBefore("Student's Closed-Book Answer:").trim().trim('"')
        val answerTokens = answer.lowercase().split(Regex("\\W+")).filter { it.length >= 3 }.toSet()
        val sourceTokens = source.lowercase().split(Regex("\\W+")).filter { it.length >= 3 }.toSet()
        val overlap = if (sourceTokens.isEmpty()) 0 else answerTokens.intersect(sourceTokens).size
        val meaningful = answer.length >= 15 && !answer.all { it.isDigit() || it.isWhitespace() }
        val score = when {
            !meaningful -> 20
            sourceTokens.isEmpty() -> 72
            else -> (50 + (overlap * 50) / sourceTokens.size.coerceAtMost(8)).coerceIn(30, 95)
        }
        val passed = score >= 60
        return JSONObject().apply {
            put("passed", passed)
            put("score", score)
            put(
                "feedback",
                if (isArabic) {
                    if (passed) "إجابة متماسكة وتوضح فهماً جيداً للفكرة الأساسية (تقييم محلي مستقل)."
                    else "حاول توضيح الفكرة الأساسية بجملة أو نقطتين من فهمك الشخصي لرفع الدقة."
                } else {
                    if (passed) "Solid recall capturing key elements (evaluated locally without Gemini)."
                    else "Try explaining the core mechanism in one or two concise points in your own words."
                }
            )
            put("missingPoints", JSONArray())
        }
    }

    private fun buildDistillMemoryResponse(userPrompt: String, isArabic: Boolean): JSONObject {
        val existing = userPrompt.substringAfter("Existing Living Consciousness:").substringBefore("Reference Imported Memories:").trim().trim('"')
        val transcript = userPrompt.substringAfter("Ending Raw Chat Transcript:").trim().trim('"').take(1200)
        val merged = buildString {
            if (existing.isNotBlank() && !existing.startsWith("None yet")) {
                appendLine(existing.take(3500))
                appendLine()
            }
            appendLine(if (isArabic) "ملخص الجلسة الأخيرة (معالجة محلية مستقلة):" else "Latest Session Synthesis (Independent Local Engine):")
            append(transcript.take(1000))
        }.trim()
        return JSONObject().apply {
            put("updatedConsciousness", merged)
            put(
                "sessionHighlights",
                JSONArray().apply {
                    put(if (isArabic) "تم حفظ السياق الأساسي محلياً بدون إرسال محادثات لـ Gemini" else "Key context preserved locally without sending transcripts to Gemini")
                }
            )
        }
    }

    private fun buildSynthesizeResponse(isArabic: Boolean): JSONObject = JSONObject().apply {
        if (isArabic) {
            put("unifiedConsciousness", "ملف وعي شخصي مبدئي مبني محلياً — يركز على التنفيذ الهادئ، وضوح الخطوة الأولى، وإدارة الوقت والميزانية بدون ضغط أو لوم.")
            put("antiVision", "تكرار أيام مشتتة بجدول غير واقعي وضغط ذهني مستمر.")
            put("vision", "إيقاع يومي هادئ ومتزن يترجم النوايا إلى خطوات فعلية باستقلالية.")
            put("oneYearGoal", "بناء نظام شخصي مستدام لإدارة الوقت، المهام، والميزانية بثبات.")
            put("oneMonthProject", "تثبيت روتين بداية يوم واضح ومراجعة أسبوعية هادئة للمهام والمصروفات.")
            put("dailyLevers", JSONArray().apply { put("تحديد أولوية واحدة واضحة صباحاً"); put("مراجعة المصروفات في دقيقتين مساءً") })
            put(
                "starterHabits",
                JSONArray().apply {
                    put(JSONObject().put("title", "تحديد أول خطوة 5 دقائق").put("frequency", "daily").put("attachedTo", "بداية اليوم").put("replaces", "تأجيل البداية"))
                }
            )
            put("partnerGreeting", "أهلاً بك في Grip MAX — نعمل معاً بهدوء ووضوح لتحويل نواياك إلى خطوات فعلية تناسب ظروفك.")
        } else {
            put("unifiedConsciousness", "Initial local partner profile focused on calm execution, clear starting steps, and sustainable time and budget management.")
            put("antiVision", "Repeating fragmented days with unrealistic schedules and constant mental friction.")
            put("vision", "A steady, independent daily rhythm turning intentions into realistic progress.")
            put("oneYearGoal", "Build a sustainable personal execution system across time, work, and finances.")
            put("oneMonthProject", "Establish a low-friction morning start and a calm weekly review.")
            put("dailyLevers", JSONArray().apply { put("Pick one realistic top priority each morning"); put("Two-minute evening budget check") })
            put(
                "starterHabits",
                JSONArray().apply {
                    put(JSONObject().put("title", "Define one 5-minute entry step").put("frequency", "daily").put("attachedTo", "Morning anchor").put("replaces", "Aimless scrolling"))
                }
            )
            put("partnerGreeting", "Welcome to Grip MAX — we will turn your intentions into calm, sustainable action on your own terms.")
        }
    }
}
