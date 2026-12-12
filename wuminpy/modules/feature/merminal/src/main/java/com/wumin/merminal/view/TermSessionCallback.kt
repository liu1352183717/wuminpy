package com.wumin.merminal.view

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.wumin.merminal.core.TerminalSession

open class TermSessionCallback(private var terminalView: TerminalView) : TerminalSession.SessionChangedCallback {

  override fun onTextChanged(changedSession: TerminalSession?) {
    terminalView.onScreenUpdated()
  }

  override fun onTitleChanged(changedSession: TerminalSession?) {

  }

  override fun onSessionFinished(finishedSession: TerminalSession?) {

  }

  override fun onClipboardText(session: TerminalSession?, text: String?) {
    text?.let {
      val clipboard = terminalView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
      val clip = ClipData.newPlainText("终端复制", it)
      clipboard.setPrimaryClip(clip)
    }
  }


  override fun onColorsChanged(session: TerminalSession?) {
    terminalView.onScreenUpdated()
  }

  override fun onOutput(session: TerminalSession?, output: String?) {
//    output?.let { _outputLiveData.postValue(it) }
  }
}
