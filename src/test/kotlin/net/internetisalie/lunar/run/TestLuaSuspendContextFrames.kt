package net.internetisalie.lunar.run

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.frame.XExecutionStack
import com.intellij.xdebugger.frame.XStackFrame
import com.intellij.xdebugger.frame.XSuspendContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import net.internetisalie.lunar.BaseDocumentTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * BUG-160: a watch is evaluated once per pause.
 *
 * The platform evaluates every watch each time it adopts a frame as current. On a pause
 * `XDebugSessionImpl` adopts the execution stack's `getTopFrame()`; once the Frames view has the
 * list from `computeStackFrames(0)` it selects index 0, and `XFramesView.processFrameSelection`
 * adopts that frame again unless it is the same object (`getCurrentStackFrame() != frame`). The
 * recorded session (`stack-loom-desktop-line9.txt` is its STACK reply) sent each watch's `EXEC`
 * twice after the pause, one per adoption.
 */
class TestLuaSuspendContextFrames : BaseDocumentTest() {
    private fun recordedPause(): XSuspendContext {
        val text =
            checkNotNull(javaClass.getResourceAsStream("/debug/mobdebug/stack-loom-desktop-line9.txt"))
                .bufferedReader()
                .readText()
        val project = myFixture.project
        val stack =
            ApplicationManager.getApplication().runReadAction<LuaRemoteStack> {
                LuaRemoteStack.create(project, text.trimEnd('\n'))
            }
        val controller = LuaDebuggerController(sessionOf(project), CoroutineScope(SupervisorJob()))
        return LuaSuspendContext(controller, stack, null)
    }

    private fun sessionOf(project: Project): XDebugSession =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XDebugSession::class.java)) { _, method, _ ->
            if (method.name == "getProject") project else null
        } as XDebugSession

    private fun framesOf(stack: XExecutionStack): List<XStackFrame> {
        val frames = mutableListOf<XStackFrame>()
        stack.computeStackFrames(
            0,
            object : XExecutionStack.XStackFrameContainer {
                override fun addStackFrames(
                    stackFrames: List<XStackFrame>,
                    last: Boolean,
                ) {
                    frames.addAll(stackFrames)
                }

                override fun errorOccurred(errorMessage: String) = error(errorMessage)
            },
        )
        return frames
    }

    private fun framesAdoptedPerPause(context: XSuspendContext): Int {
        val stack = assertNotNull(context.activeExecutionStack)
        return if (framesOf(stack).first() === stack.topFrame) 1 else 2
    }

    @Test
    fun testOneFrameIsAdoptedPerPause() {
        assertEquals(1, framesAdoptedPerPause(recordedPause()))
    }

    /** The adopted frame is the stack's first entry, so its Variables come from the first pause. */
    @Test
    fun testTopFrameCarriesTheFirstStackEntry() {
        val top = assertNotNull(recordedPause().activeExecutionStack?.topFrame) as LuaStackFrame

        assertNotNull(top.entry?.upvalues?.getVariable("count"))
    }
}
