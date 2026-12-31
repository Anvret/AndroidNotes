package com.anvret.androidnotes.prototype

import android.content.Context

/** The libraries in this build: see `pdfLibs` in `app/build.gradle.kts`. */
fun pdfAssemblers(context: Context?): List<PdfAssembler> =
    listOfNotNull(openPdfAssembler(context), pdfBoxAssembler(context))
