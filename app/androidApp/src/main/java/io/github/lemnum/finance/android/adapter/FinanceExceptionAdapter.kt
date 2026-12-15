package io.github.lemnum.finance.android.adapter

import android.util.Log
import com.tencent.kuikly.core.render.android.adapter.IKRUncaughtExceptionHandlerAdapter

object FinanceExceptionAdapter : IKRUncaughtExceptionHandlerAdapter {

    private const val TAG = "KuiklyError"

    override fun uncaughtException(throwable: Throwable) {
        Log.e(TAG, throwable.stackTraceToString())
    }
}
