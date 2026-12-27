package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.proactive.DayResult
import com.wangzan101.ultronpro.core.proactive.DigestPool
import com.wangzan101.ultronpro.core.proactive.LearnTuning
import com.wangzan101.ultronpro.core.proactive.ProactiveCall
import com.wangzan101.ultronpro.core.proactive.NoticeNotes
import com.wangzan101.ultronpro.core.proactive.NotesResult
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

// Learning: Model calls for summary summaries and note summaries
/**
 * Requests for day, week, and monthly summaries and commons: agree, build models, pause after failure, all the same as other batches. [begin] Before sending a request, note which one you are doing;
 * [request] Adjusting the model; [apply] Record the results of what you have read in [pool], and return to the line written in the log; [tried] Increase the number of failures for this copy by one
 * (Only if the model replies wrong or the reply is not understood counts; Never connected at all).
 */
internal fun LearnRunner.sendRollup(
    scope: CoroutineScope, what: String, call: ProactiveCall, pool: DigestPool, begin: () -> Unit,
    request: suspend (ChatModel, String, java.time.ZoneId) -> DayResult, apply: (DayResult.Done) -> String, tried: () -> Unit,
) {
    val consented = consent() ?: return publish(LearnStatus.NeedsConsent)
    val built = try {
        hooks.model(call)
    } catch (e: Exception) {
        log("learn model unavailable: ${e.javaClass.simpleName}")
        failed(clock())
        return publish(LearnStatus.Waiting)
    }
    if (built == null) return publish(LearnStatus.NoModel)
    if (!consented.covers(built.target)) {
        log("$what not sent: target is not the consented one")
        return publish(LearnStatus.NeedsConsent)
    }
    val model = built.model
    val lang = language()
    val z = zone()
    begin()
    publish(LearnStatus.Sending)
    val job = scope.launch(start = CoroutineStart.LAZY) {
        val result = try {
            request(model, lang, z)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("$what request failed: ${e.javaClass.simpleName}")
            DayResult.Failed()
        }
        if (inFlight !== coroutineContext.job) return@launch
        inFlight = null
        slot.release(this@sendRollup)
        dayInFlight = null
        spanInFlight = null
        try {
            // Items that were cleared along the way (replaced with a new one) are not written back this time
            val stillOk = digestPool === pool &&
                runCatching { on() && digest() && consent() == consented && consented.covers(hooks.target()) }.getOrDefault(false)
            if (!stillOk) {
                log("$what dropped: switch or consent changed")
            } else when (result) {
                is DayResult.Done -> {
                    val summary = apply(result)
                    saveDigest(pool)
                    failures = 0
                    holdUntilMs = 0L
                    val drops = result.dropped.entries.joinToString(",") { "${it.key}=${it.value}" }
                    log("$what: $summary" + if (drops.isEmpty()) "" else ", dropped $drops")
                }
                is DayResult.Failed -> {
                    failed(clock())
                    if (!result.unreachable) tried()
                    log("$what failed: unreachable=${result.unreachable}")
                }
                DayResult.BudgetExhausted -> budgetOutDay = dayOf(clock())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("$what apply failed: ${e.javaClass.simpleName}")
            failed(clock())
            tried()
        }
        // First, call the waiting judgment (judgment first), then see if you have anything else to post
        slot.wakeOthers(this@sendRollup)
        evaluate()
    }
    slot.take(this)
    inFlight = job
    job.start()
}

/**
 * Level 1 of the day's message summary: The original text of the notification that the app has not yet summarized (the oldest one is released first, with the most [LearnTuning.NOTES_BATCH_MAX] paragraphs per batch) to the model to deliver a few sentences.
 * Agree, build models, pause after failure—all just like those summarizing topics. After this batch returns: those who understand it write down sentences; If the model responds incorrectly or the replies are unreadable, it counts as being done
 * (No more distribution in the same batch); Things that weren't connected at all or were canceled (like the lock screen or switch changed) don't count—save for next time.
 */
internal fun LearnRunner.sendNotes(scope: CoroutineScope, packageName: String) {
    val j = journal ?: return publish(LearnStatus.Waiting)
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    val consented = consent() ?: return publish(LearnStatus.NeedsConsent)
    val batch = j.pending(packageName, LearnTuning.NOTES_BATCH_MAX)
    if (batch.isEmpty()) return publish(LearnStatus.Idle)
    val built = try {
        hooks.model(ProactiveCall.Notes)
    } catch (e: Exception) {
        log("learn model unavailable: ${e.javaClass.simpleName}")
        failed(clock())
        return publish(LearnStatus.Waiting)
    }
    if (built == null) return publish(LearnStatus.NoModel)
    if (!consented.covers(built.target)) {
        log("notes not sent: target is not the consented one")
        return publish(LearnStatus.NeedsConsent)
    }
    val model = built.model
    val lang = language()
    val z = zone()
    notesApp = packageName
    publish(LearnStatus.Sending)
    val job = scope.launch(start = CoroutineStart.LAZY) {
        val result = try {
            NoticeNotes(model, lang).note(packageName, batch, z)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("notes request failed: ${e.javaClass.simpleName}")
            NotesResult.Failed()
        }
        if (inFlight !== coroutineContext.job) return@launch
        inFlight = null
        slot.release(this@sendNotes)
        notesApp = null
        try {
            // If the log or sentences were cleared along the way (replaced with a new one), this time the result cannot be written back: it will bring back what was cleared
            val stillOk = journal === j && digestPool === pool &&
                runCatching { on() && digest() && eligible(packageName) && consent() == consented && consented.covers(hooks.target()) }
                    .getOrDefault(false)
            if (!stillOk) {
                log("notes result dropped: switch, app or consent changed")
            } else when (result) {
                is NotesResult.Noted -> {
                    val before = pool.data()
                    val added = pool.add(packageName, batch, result.notes, z, clock())
                    pool.expire(dayOf(clock()))
                    // After saving the sentence, I marked the original text as "done" alongside it: the intermediate process disappeared, and at worst, the same batch was summarized again without losing it
                    if (saveDigest(pool)) {
                        j.markNoted(batch)
                        saveJournal()
                        failures = 0
                        holdUntilMs = 0L
                        val drops = result.dropped.entries.joinToString(",") { "${it.key}=${it.value}" }
                        log("notes batch: ${batch.size} entries, $added notes" + if (drops.isEmpty()) "" else ", dropped $drops")
                    } else {
                        // Sentence not saved: This batch is not considered done. If the original text is still marked as "done it" and remains, after rebooting the sentence will disappear and the original text will no longer be queued,
                        // This batch is lost forever. The sentences in memory were also reverted—if they were kept, the next time they summarized this batch, it would be heavier
                        restoreDigest(before)
                        failed(clock())
                        log("notes batch not kept: ${batch.size} entries, digest save failed")
                    }
                }
                is NotesResult.Failed -> {
                    failed(clock())
                    if (!result.unreachable) {
                        j.markNoted(batch)
                        saveJournal()
                    }
                    log("notes batch failed: ${batch.size} entries, unreachable=${result.unreachable}")
                }
                NotesResult.BudgetExhausted -> budgetOutDay = dayOf(clock())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("notes apply failed: ${e.javaClass.simpleName}")
            failed(clock())
        }
        // First, call the waiting judgment (judgment first), then see if you have anything else to post
        slot.wakeOthers(this@sendNotes)
        evaluate()
    }
    slot.take(this)
    inFlight = job
    job.start()
}
