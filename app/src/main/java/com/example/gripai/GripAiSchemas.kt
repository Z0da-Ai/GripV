package com.example.gripai

import com.google.firebase.ai.type.Schema

enum class GripAiTaskSchema {
    AGENT,
    LIFE_RESET,
    MIRROR_ANALYSIS,
    CHUNK_TASK,
    VERIFY_RECALL,
    DISTILL_MEMORY,
    SYNTHESIZE_CONSCIOUSNESS
}

object GripAiSchemas {

    fun schemaFor(task: GripAiTaskSchema): Schema = when (task) {
        GripAiTaskSchema.AGENT -> agentSchema
        GripAiTaskSchema.LIFE_RESET -> lifeResetSchema
        GripAiTaskSchema.MIRROR_ANALYSIS -> mirrorSchema
        GripAiTaskSchema.CHUNK_TASK -> chunkSchema
        GripAiTaskSchema.VERIFY_RECALL -> recallGradeSchema
        GripAiTaskSchema.DISTILL_MEMORY -> distillMemorySchema
        GripAiTaskSchema.SYNTHESIZE_CONSCIOUSNESS -> synthesizeConsciousnessSchema
    }

    val agentSchema: Schema = Schema.obj(
        properties = mapOf(
            "reply" to Schema.string(description = "Direct, calm, helpful plain-text reply in user's language/dialect"),
            "mood" to Schema.enumeration(
                values = listOf(
                    "happy", "excited", "listening", "reading", "lightbulb",
                    "stern", "sleeping", "celebrating", "peeking", "confused"
                ),
                description = "Gripo mascot expression"
            ),
            "spendingAdvice" to Schema.string(description = "Calm non-judgmental financial note if relevant, else empty string"),
            "tasks" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(),
                        "subject" to Schema.string(),
                        "estimatedMinutes" to Schema.integer(),
                        "microSteps" to Schema.array(
                            items = Schema.obj(
                                properties = mapOf(
                                    "text" to Schema.string(),
                                    "minutes" to Schema.integer()
                                )
                            )
                        )
                    )
                )
            ),
            "calendarBlocks" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(),
                        "startTime" to Schema.string(description = "24h HH:MM format"),
                        "durationMin" to Schema.integer(),
                        "category" to Schema.enumeration(listOf("lecture", "study", "personal", "rest")),
                        "isFirstLecture" to Schema.boolean(),
                        "prepMinutesBefore" to Schema.integer()
                    ),
                    optionalProperties = listOf("isFirstLecture", "prepMinutesBefore")
                )
            ),
            "intentions" to Schema.array(
                items = Schema.obj(
                    properties = mapOf("text" to Schema.string())
                )
            )
        )
    )

    val lifeResetSchema: Schema = Schema.obj(
        properties = mapOf(
            "reply" to Schema.string(),
            "stage" to Schema.integer(),
            "mood" to Schema.string(),
            "blueprintUpdate" to Schema.obj(
                properties = mapOf(
                    "antiVision" to Schema.string(),
                    "vision" to Schema.string(),
                    "oneYearGoal" to Schema.string(),
                    "oneMonthProject" to Schema.string(),
                    "dailyLevers" to Schema.array(items = Schema.string()),
                    "constraints" to Schema.array(items = Schema.string())
                ),
                optionalProperties = listOf(
                    "antiVision", "vision", "oneYearGoal", "oneMonthProject", "dailyLevers", "constraints"
                )
            )
        ),
        optionalProperties = listOf("blueprintUpdate")
    )

    val mirrorSchema: Schema = Schema.obj(
        properties = mapOf(
            "unfairAdvantages" to Schema.string(),
            "blindSpots" to Schema.string(),
            "rootIssues" to Schema.string(),
            "actionPlan" to Schema.string(),
            "lifeBalanceMap" to Schema.string(),
            "deepQuestions" to Schema.array(items = Schema.string())
        )
    )

    val chunkSchema: Schema = Schema.obj(
        properties = mapOf(
            "suggestedTitle" to Schema.string(),
            "subject" to Schema.string(),
            "estimatedMinutes" to Schema.integer(),
            "steps" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "text" to Schema.string(),
                        "minutes" to Schema.integer()
                    )
                )
            )
        )
    )

    val recallGradeSchema: Schema = Schema.obj(
        properties = mapOf(
            "passed" to Schema.boolean(),
            "score" to Schema.integer(),
            "feedback" to Schema.string(),
            "missingPoints" to Schema.array(items = Schema.string())
        )
    )

    val distillMemorySchema: Schema = Schema.obj(
        properties = mapOf(
            "updatedConsciousness" to Schema.string(),
            "sessionHighlights" to Schema.array(items = Schema.string())
        )
    )

    val synthesizeConsciousnessSchema: Schema = Schema.obj(
        properties = mapOf(
            "unifiedConsciousness" to Schema.string(),
            "antiVision" to Schema.string(),
            "vision" to Schema.string(),
            "oneYearGoal" to Schema.string(),
            "oneMonthProject" to Schema.string(),
            "dailyLevers" to Schema.array(items = Schema.string()),
            "starterHabits" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(),
                        "frequency" to Schema.enumeration(listOf("daily", "weekly")),
                        "attachedTo" to Schema.string(),
                        "replaces" to Schema.string()
                    )
                )
            ),
            "partnerGreeting" to Schema.string()
        )
    )
}
