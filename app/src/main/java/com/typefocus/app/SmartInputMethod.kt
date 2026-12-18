package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.annotation.TargetApi
import android.view.inputmethod.EditorInfo

/** Selection metadata only. Do not clear, replace, read or store TitanKeys composing text. */
@TargetApi(33)
internal class SmartInputMethod(service:AccessibilityService): InputMethod(service) {
    private var editorPackage:String?=null
    fun clearShortcutModifiers(pkg:String, mask:Int) {
        if(mask==0 || pkg!=editorPackage) return
        currentInputConnection?.clearMetaKeyStates(mask)
    }
    var session=0L
        private set
    var compositionClear=false
        private set
    override fun onStartInput(attribute:EditorInfo,restarting:Boolean) { editorPackage=attribute.packageName; session++; compositionClear=false }
    override fun onFinishInput() { editorPackage=null; session++; compositionClear=false }
    override fun onUpdateSelection(oldSelStart:Int,oldSelEnd:Int,newSelStart:Int,newSelEnd:Int,candidatesStart:Int,candidatesEnd:Int) {
        compositionClear=newSelStart>=0 && newSelEnd>=0 && candidatesStart<0 && candidatesEnd<0
    }
}
