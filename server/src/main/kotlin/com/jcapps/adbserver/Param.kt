package com.jcapps.adbserver

import com.google.gson.Gson

/**
 * Shared state handed to every endpoint: the Gson instance used for all JSON responses. (The
 * original also held the one valid token here; see [SharedServer] for the tokens now.)
 */
// obf: C0174 (fields: f364 = gson; f363 = token, removed)
data class Param(val gson: Gson)
