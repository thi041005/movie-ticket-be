package com.example.androidApp.services

class ChatException(
    val status: Int,
    val publicMessage: String
) : RuntimeException(publicMessage)
