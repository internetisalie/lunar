/*
 * Copyright 2011 Jon S Akhtar (Sylvanaar)
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */
package net.internetisalie.lunar.run

import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.frame.XExecutionStack
import com.intellij.xdebugger.frame.XSuspendContext

/**
 * The suspend context raised on each pause. Builds the frames once from the STACK reply, so the top
 * frame the session adopts is the first frame the Frames view lists (BUG-160, BUG-523). Holds no
 * `Project`; frames take it from [controller]. Mirrors `redis/debug/LuaLdbSuspendContext`.
 */
class LuaSuspendContext(
    private val controller: LuaDebuggerController,
    private val stack: LuaRemoteStack,
    private val position: XSourcePosition?,
) : XSuspendContext() {
    private val executionStack: LuaExecutionStack = initExecutionStack()

    override fun getActiveExecutionStack(): XExecutionStack = executionStack

    override fun getExecutionStacks(): Array<XExecutionStack?> = arrayOf(executionStack)

    private fun initExecutionStack(): LuaExecutionStack {
        val frames = stack.entries.mapIndexed { index, entry -> stackFrame(entry, index == 0) }
        return LuaExecutionStack(frames.ifEmpty { listOf(LuaStackFrame(controller.project, controller, position, 0)) })
    }

    /** The top frame shows the pause position, which is where the platform draws the execution point. */
    private fun stackFrame(
        entry: LuaRemoteStackEntry,
        isTop: Boolean,
    ): LuaStackFrame {
        val frame = entry.frame
        if (frame.file == C_FRAME_FILE) return LuaStackFrame(controller.project, controller, null, frame.index)
        val framePosition = LuaPosition.createLocalPosition(frame.virtualFile, frame.line)
        val shownPosition = if (isTop) position ?: framePosition else framePosition
        return LuaStackFrame(controller.project, controller, shownPosition, frame.name, frame.index, entry)
    }

    private companion object {
        const val C_FRAME_FILE = "=[C]"
    }
}
