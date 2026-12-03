package dev.aether.chatapp.core.agent

import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.WrapFactory

/**
 * JavaScript with no Java types, no network and no filesystem. [files] is a
 * read-only snapshot of attached text. A runaway loop stops after a fixed
 * number of instructions. The chat runs this inside [CodeSandboxService],
 * a process with no permissions of its own.
 */
object ScriptSandbox {
    const val MAX_SOURCE = 8_000
    const val MAX_OUTPUT = 8_000
    const val MAX_INSTRUCTIONS = 200_000

    fun run(source: String, files: Map<String, String>): String {
        if (source.isBlank()) return "The script is empty."
        if (source.length > MAX_SOURCE) return "The script is too long."
        ensureFactory()
        (ContextFactory.getGlobal() as? SandboxContextFactory)?.resetBudget()
        val cx = Context.enter()
        try {
            val scope = cx.initSafeStandardObjects()
            val filesObj = cx.newObject(scope)
            var budget = 48_000
            for ((name, text) in files) {
                if (budget <= 0) break
                val slice = text.take(budget)
                budget -= slice.length
                filesObj.put(name, filesObj, slice)
            }
            scope.put("files", scope, filesObj)
            val logs = cx.newArray(scope, 0)
            scope.put("__logs", scope, logs)
            // The script is the body of a function, so `return` works.
            // Breaking out of that function still stays inside this scope.
            val wrapped = "function log(value) { __logs.push(String(value)); }\n(function() {\n$source\n})()"
            val value = cx.evaluateString(scope, wrapped, "script", 1, null)
            val printed = arrayText(logs)
            val returned = resultText(value)
            return listOf(printed, returned).filter { it.isNotBlank() }.joinToString("\n").ifBlank { "(no output)" }.take(MAX_OUTPUT)
        } catch (e: ScriptTooLong) {
            return "Script failed: ${e.message}"
        } catch (e: RhinoException) {
            return failed(e)
        } catch (e: RuntimeException) {
            return failed(e)
        } finally {
            Context.exit()
        }
    }

    private fun arrayText(logs: Scriptable): String {
        val length = (logs.get("length", logs) as? Number)?.toInt() ?: return ""
        return (0 until length).joinToString("\n") { index -> Context.toString(logs.get(index, logs)) }
    }

    private fun failed(error: Throwable): String {
        val line = error.message?.lineSequence()?.firstOrNull()?.take(300) ?: "error"
        return "Script failed: $line"
    }

    private fun resultText(value: Any?): String {
        if (value == null || value is Undefined) return ""
        val text = Context.toString(value)
        return if (text.endsWith(".0")) text.dropLast(2) else text
    }

    @Synchronized
    private fun ensureFactory() {
        if (ContextFactory.getGlobal() is SandboxContextFactory) return
        ContextFactory.initGlobal(SandboxContextFactory())
    }
}

private class ScriptTooLong : Error("Script ran too long.")

private class SandboxContextFactory : ContextFactory() {
    private val seen = ThreadLocal.withInitial { 0 }

    fun resetBudget() {
        seen.set(0)
    }

    override fun makeContext(): Context {
        val cx = super.makeContext()
        cx.setOptimizationLevel(-1)
        cx.setInstructionObserverThreshold(10_000)
        cx.setMaximumInterpreterStackDepth(80)
        cx.setClassShutter(ClassShutter { false })
        cx.setWrapFactory(WrapFactory())
        return cx
    }

    override fun observeInstructionCount(cx: Context, instructionCount: Int) {
        // Rhino resets its own counter after every callback, so each call is
        // only one slice of about the threshold, not the total.
        val total = (seen.get() ?: 0) + instructionCount
        seen.set(total)
        if (total > ScriptSandbox.MAX_INSTRUCTIONS) throw ScriptTooLong()
    }
}
