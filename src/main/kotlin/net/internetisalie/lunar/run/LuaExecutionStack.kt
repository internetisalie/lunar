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

import com.intellij.xdebugger.frame.XExecutionStack
import com.intellij.xdebugger.frame.XStackFrame
import net.internetisalie.lunar.LuaBundle

/**
 * The paused thread's frames, built once per pause (BUG-160). [getTopFrame] is the first of the
 * same frames [computeStackFrames] lists: the platform adopts the top frame on the pause, and the
 * Frames view adopts its first frame again unless it is that same object, evaluating every watch
 * each time.
 */
class LuaExecutionStack(
    private val frames: List<XStackFrame>,
) : XExecutionStack(LuaBundle.message("debug.stack.thread.main")) {
    override fun getTopFrame(): XStackFrame? = frames.firstOrNull()

    override fun computeStackFrames(
        firstFrameIndex: Int,
        container: XStackFrameContainer,
    ) {
        container.addStackFrames(frames.drop(firstFrameIndex), true)
    }
}
