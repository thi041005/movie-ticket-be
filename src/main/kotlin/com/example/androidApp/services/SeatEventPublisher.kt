package com.example.androidApp.services

import com.example.androidApp.config.SeatStatusUpdate
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

@Component
class SeatEventPublisher(
    private val messagingTemplate: SimpMessagingTemplate
) {
    fun publishAfterCommit(
        showtimeId: Int,
        seatId: Int,
        state: Int,
        userId: Int
    ) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) {
            "Phải gọi publishAfterCommit trong transaction"
        }

        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() {
                    messagingTemplate.convertAndSend(
                        "/topic/seats$showtimeId",
                        SeatStatusUpdate(
                            seatId = seatId,
                            showtimeId = showtimeId,
                            state = state,
                            userId = userId
                        )
                    )
                }
            }
        )
    }
}