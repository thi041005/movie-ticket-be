package com.example.androidApp.services

import com.example.androidApp.dtos.HoldSeatReq
import com.example.androidApp.dtos.SeatDTO
import com.example.androidApp.models.SeatHold
import com.example.androidApp.repositories.*
import jakarta.transaction.Transactional
import org.springframework.stereotype.Service
import org.springframework.messaging.simp.SimpMessagingTemplate
import java.time.LocalDateTime

@Service
class SeatService(
    private val seatRepository: SeatRepository,
    private val showtimeRepository: ShowtimeRepository,
    private val userRepository: UserRepository,
    private val seatHoldRepo: SeatHoldRepo,
    private val bookingSeatRepository: BookingSeatRepository,
    val messageTemplate: SimpMessagingTemplate,
    private val seatEventPublisher: SeatEventPublisher

) {

    @Transactional()
    fun getSeatsByShowtime(
        showtimeId: Int,
        userId: Int
    ): List<SeatDTO> {

        val showtime = showtimeRepository.findById(showtimeId)
            .orElseThrow {
                IllegalArgumentException("Suất chiếu không tồn tại")
            }

        val now = LocalDateTime.now()

        val bookingsBySeat = bookingSeatRepository
            .findByShowtimeId(showtimeId)
            .groupBy { it.seat.id }

        val holdsBySeat = seatHoldRepo
            .findSeatHoldByShowtimeId(showtimeId)
            .filter { it.holdTime.isAfter(now) }
            .groupBy { it.seat.id }

        return seatRepository
            .findByAuditoriumId(showtime.auditorium.id)
            .map { seat ->

                val bookingSeats = bookingsBySeat[seat.id].orEmpty()
                val holds = holdsBySeat[seat.id].orEmpty()

                val sold = bookingSeats.any {
                    it.booking?.status == 1
                }

                val pending = bookingSeats.any {
                    val booking = it.booking

                    booking?.status == 0 &&
                            booking.expiresAt?.isAfter(now) == true
                }

                val state = when {
                    sold -> SeatState.SOLD.code

                    pending -> SeatState.HELD_BY_OTHER.code

                    holds.any { it.userId != userId } ->
                        SeatState.HELD_BY_OTHER.code

                    holds.any { it.userId == userId } ->
                        SeatState.HELD_BY_ME.code

                    else -> SeatState.AVAILABLE.code
                }

                SeatDTO(
                    id = seat.id,
                    row = seat.row,
                    col = seat.col,
                    type = seat.seatType,
                    price = seat.seatType.price,
                    state = state
                )
            }
    }


    fun SeatHold.isExpired(): Boolean {
        return this.holdTime?.isBefore(LocalDateTime.now()) ?: true
    }


    @Transactional
    fun holdSeat(request: HoldSeatReq): Boolean {

        // 1. Khóa suất chiếu
        val showtime = showtimeRepository
            .findByIdForUpdate(request.showtimeId)
            ?: throw IllegalArgumentException(
                "Suất chiếu không tồn tại"
            )

        // 2. Kiểm tra ghế
        val seat = seatRepository.findById(request.seatId)
            .orElseThrow {
                IllegalArgumentException("Ghế không tồn tại")
            }

        require(seat.auditorium.id == showtime.auditorium.id) {
            "Ghế không thuộc phòng chiếu của suất chiếu"
        }

        val now = LocalDateTime.now()

        // 3. Kiểm tra booking đang chiếm ghế
        val takenSeats = bookingSeatRepository.findTakenSeatIds(
            request.showtimeId,
            listOf(request.seatId),
            now
        )

        if (takenSeats.isNotEmpty()) {
            return false
        }

        // 4. Kiểm tra lượt giữ tạm
        val hold = seatHoldRepo
            .findSeatHoldBySeatIdAndShowtimeId(
                request.seatId,
                request.showtimeId
            )

        if (hold != null && hold.holdTime.isAfter(now)) {
            return hold.userId == request.userId
        }

        // 5. Xóa lượt giữ hết hạn
        hold?.let {
            seatHoldRepo.delete(it)
            seatHoldRepo.flush()
        }

        // 6. Tạo lượt giữ mới
        seatHoldRepo.saveAndFlush(
            SeatHold(
                seat = seat,
                showtime = showtime,
                userId = request.userId,
                holdTime = now.plusMinutes(3)
            )
        )

        // 7. Gửi sự kiện khi commit thành công
        seatEventPublisher.publishAfterCommit(
            request.showtimeId,
            seat.id,
            SeatState.HELD_BY_OTHER.code,
            request.userId
        )

        return true
    }

    @Transactional
    fun cancelHold(request: HoldSeatReq): Boolean {

        // 1. Khóa suất chiếu
        showtimeRepository
            .findByIdForUpdate(request.showtimeId)
            ?: return false

        // 2. Tìm lượt giữ ghế
        val hold = seatHoldRepo
            .findSeatHoldBySeatIdAndShowtimeId(
                request.seatId,
                request.showtimeId
            ) ?: return false

        // 3. Kiểm tra quyền sở hữu
        if (hold.userId != request.userId) {
            return false
        }

        // 4. Xóa lượt giữ
        seatHoldRepo.delete(hold)
        seatHoldRepo.flush()

        val now = LocalDateTime.now()

        // 5. Kiểm tra ghế đã thuộc booking nào chưa
        val bookingSeats = bookingSeatRepository
            .findByShowtimeId(request.showtimeId)
            .filter { it.seat.id == request.seatId }

        val state = when {
            bookingSeats.any {
                it.booking?.status == 1
            } -> SeatState.SOLD.code

            bookingSeats.any {
                it.booking?.status == 0 &&
                        it.booking?.expiresAt?.isAfter(now) == true
            } -> SeatState.HELD_BY_OTHER.code

            else -> SeatState.AVAILABLE.code
        }

        // 6. Phát sự kiện sau commit
        seatEventPublisher.publishAfterCommit(
            request.showtimeId,
            request.seatId,
            state,
            request.userId
        )

        return true
    }

}

enum class SeatState(val code: Int) {
    AVAILABLE(0),
    HELD_BY_OTHER(1),
    HELD_BY_ME(2),
    SOLD(3)
}