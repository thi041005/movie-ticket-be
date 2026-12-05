package com.example.androidApp.services

import com.cloudinary.Cloudinary
import com.example.androidApp.controllers.user.SepayWebhookPayload
import com.example.androidApp.dtos.BookingRequest
import com.example.androidApp.dtos.BookingResponse
import com.example.androidApp.models.Booking
import com.example.androidApp.models.BookingSeat
import com.example.androidApp.models.Ticket
import com.example.androidApp.repositories.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import org.springframework.stereotype.Service
import java.net.URLEncoder
import java.time.LocalDateTime
import com.google.zxing.qrcode.QRCodeWriter
import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.imageio.ImageIO

@Service
class BookingService(
    private val bookingRepository: BookingRepository,
    private val userRepository: UserRepository,
    private val showtimeRepository: ShowtimeRepository,
    private val seatRepository: SeatRepository,
    private val bookingSeatRepository: BookingSeatRepository,
    private val ticketRepository: TicketRepository,
    private val seatEventPublisher: SeatEventPublisher,
    private val seatHoldRepo: SeatHoldRepo,
    private val cloudinary: Cloudinary,
    private val bookingCode: BookingCode,
    @Value("\${payment.bank-code}") private val bankCode: String,
    @Value("\${payment.account-number}") private val accountNumber: String,

    ) {
    private val log = LoggerFactory.getLogger(javaClass)
    fun Booking.isExpired(): Boolean {
        return this.expiresAt?.isBefore(LocalDateTime.now()) ?: true
    }

    @Transactional
    fun cancelBooking(bookingId: Int, userId: Int): Boolean {

        val showtimeId = bookingRepository.findShowtimeId(bookingId)
            ?: throw IllegalArgumentException("Booking không tồn tại")

        showtimeRepository.findByIdForUpdate(showtimeId)
            ?: throw IllegalArgumentException("Showtime không tồn tại")

        val booking = bookingRepository.findByIdForUpdate(bookingId)
            ?: throw IllegalArgumentException("Không tìm thấy booking")

        if (booking.user.id != userId) {
            throw IllegalArgumentException("Không có quyền hủy booking")
        }

        if (booking.status != BookingStatus.PENDING) {
            return false
        }

        booking.status = BookingStatus.CANCELLED

        bookingSeatRepository.findByBookingId(bookingId).forEach {
            seatEventPublisher.publishAfterCommit(
                showtimeId,
                it.seat.id,
                SeatState.AVAILABLE.code,
                userId
            )
        }
        return true
    }

    fun generateVietQRUrl(total: Double, info: String): String {
        val base = "https://img.vietqr.io/image"
        val addInfo = URLEncoder.encode(info, "UTF-8").replace("+", "%20")   // dấu cách thành %20 cho chắc
        return "$base/$bankCode-$accountNumber-print.png?amount=${total.toLong()}&addInfo=$addInfo"
    }


    @Transactional
    fun createBooking(request: BookingRequest): BookingResponse {

        val user = userRepository.findById(request.userId)
            .orElseThrow { Exception("Không tìm thấy người dùng") }

        // 1. Khóa suất chiếu
        val showtime = showtimeRepository
            .findByIdForUpdate(request.showtimeId)
            ?: throw Exception("Không tìm thấy suất chiếu")

        val seatIds = request.seatIds
            .map { it.toInt() }
            .distinct()

        require(seatIds.isNotEmpty()) {
            "Vui lòng chọn ít nhất một ghế"
        }

        val now = LocalDateTime.now()

        // 2. Không cho đặt ghế người khác đang giữ tạm
        seatIds.forEach { seatId ->
            val hold = seatHoldRepo
                .findSeatHoldBySeatIdAndShowtimeId(
                    seatId,
                    request.showtimeId
                )

            if (hold != null &&
                hold.holdTime.isAfter(now) &&
                hold.userId != request.userId
            ) {
                throw IllegalStateException(
                    "Ghế $seatId đang được người khác giữ"
                )
            }
        }

        // 3. Kiểm tra booking đang chiếm ghế
        if (bookingSeatRepository.findTakenSeatIds(
                request.showtimeId,
                seatIds,
                now
            ).isNotEmpty()
        ) {
            throw IllegalStateException("Ghế đã có người đặt")
        }

        // 4. Validate ghế và tạo BookingSeat
        val bookingSeats = seatIds.map { seatId ->
            val seat = seatRepository.findById(seatId)
                .orElseThrow { Exception("Không tìm thấy ghế $seatId") }

            require(seat.auditorium.id == showtime.auditorium.id) {
                "Ghế $seatId không thuộc phòng chiếu"
            }

            BookingSeat(
                seat = seat,
                showtime = showtime,
                booking = null,
                price = seat.seatType.price
            )
        }

        // 5. Backend tự tính tổng tiền
        val total = bookingSeats.sumOf { it.price.toDouble() }

        val booking = Booking(
            user = user,
            showtime = showtime,
            status = 0,
            total = total,
            qrUrl = "",
            bookingSeats = bookingSeats,
            expiresAt = LocalDateTime.now().plusMinutes(10)
        )

        bookingSeats.forEach { it.booking = booking }

        // 6. Lưu booking
        val savedBooking = bookingRepository.saveAndFlush(booking)

        val transferContent = bookingCode.of(savedBooking.id)
        savedBooking.qrUrl = generateVietQRUrl(total, transferContent)

        val finalBooking = bookingRepository.save(savedBooking)

        // 7. Chuyển SeatHold -> Booking PENDING
        seatIds.forEach { seatId ->
            val hold = seatHoldRepo
                .findSeatHoldBySeatIdAndShowtimeId(
                    seatId,
                    request.showtimeId
                )

            if (hold?.userId == request.userId) {
                seatHoldRepo.delete(hold)
            }

            seatEventPublisher.publishAfterCommit(
                request.showtimeId,
                seatId,
                SeatState.HELD_BY_OTHER.code,
                request.userId
            )
        }

        return BookingResponse(
            "Đã tạo thanh toán thành công",
            bookingId = finalBooking.id,
            qrUrl = finalBooking.qrUrl
        )
    }


    fun genQRCode(text: String): ByteArray {
        val qrCode = QRCodeWriter()
        val hints = mapOf(
            EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val bitMatrix: BitMatrix = qrCode.encode(text, BarcodeFormat.QR_CODE, 300, 300, hints)

        val width = bitMatrix.width
        val height = bitMatrix.height
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_BGR)
        for (x in 0 until width) {
            for (y in 0 until height) {
                image.setRGB(x, y, if (bitMatrix[x, y]) 0x000000 else 0xffffff)
            }
        }
        val byteArrOutputStream = ByteArrayOutputStream()
        try {
            ImageIO.write(image, "PNG", byteArrOutputStream)

        } catch (e: Exception) {
            throw RuntimeException(" Không thể ghi dữ liệu hình ảnh vào byte array ${e.message}")
        }
        return byteArrOutputStream.toByteArray()
    }


    @Transactional
    fun processPayment(p: SepayWebhookPayload): Boolean {

        if (p.transferType != null && p.transferType != "in") {
            log.info(
                "Sepay {}: bỏ qua transferType={}",
                p.id, p.transferType
            )
            return false
        }

        val bookingId = bookingCode.parse(p.code)
            ?: bookingCode.parse(p.content)
            ?: return false

        // 1. Thống nhất lock Showtime -> Booking
        val showtimeId = bookingRepository.findShowtimeId(bookingId)
            ?: return false

        showtimeRepository.findByIdForUpdate(showtimeId)
            ?: return false

        val booking = bookingRepository.findByIdForUpdate(bookingId)
            ?: return false

        val formatter = DateTimeFormatter.ofPattern(
            "yyyy-MM-dd HH:mm:ss"
        )

        val payTime = p.transactionDate?.let {
            runCatching {
                LocalDateTime.parse(it, formatter)
            }.getOrNull()
        } ?: LocalDateTime.now()

        val bookingSeats = bookingSeatRepository
            .findByBookingId(booking.id)

        // 2. Webhook lặp lại
        if (booking.status == 1) {
            if (!ticketRepository.existsByBookingId(booking.id)) {
                issueTicket(booking, bookingSeats, payTime)
            }
            return true
        }

        // 3. Không xác nhận booking đã hủy hoặc hết hạn
        if (booking.status != 0) {
            log.warn(
                "Booking {} không còn PENDING, giao dịch {} cần đối soát",
                bookingId, p.id
            )
            return false
        }

        // 4. Kiểm tra số tiền
        if (p.transferAmount < booking.total) {
            log.warn("Booking {} thanh toán thiếu", bookingId)
            return false
        }

        // 5. Kiểm tra hết hạn
        if (booking.isExpired()) {
            log.warn("Booking {} đã hết hạn", bookingId)
            return false
        }

        // 6. Xác nhận thanh toán
        booking.status = 1
        booking.paymentTime = p.transactionDate
            ?: payTime.format(formatter)

        // 7. Thông báo trạng thái SOLD sau commit
        bookingSeats.forEach { bookingSeat ->
            seatEventPublisher.publishAfterCommit(
                showtimeId,
                bookingSeat.seat.id,
                SeatState.SOLD.code,
                booking.user.id
            )
        }

        // 8. Phát hành vé
        issueTicket(booking, bookingSeats, payTime)

        return true
    }

    // Lỗi tạo vé (Cloudinary...) chỉ ghi log, không làm mất việc xác nhận thanh toán
    private fun issueTicket(booking: Booking, bookingSeats: List<BookingSeat>, payTime: LocalDateTime) {
        try {
            val seatSum = bookingSeats.joinToString(" ") { "${it.seat.row}${it.seat.col}" }
            val qrContent = " Mã đặt vé:${booking.id}|Ghế: $seatSum|Phong: ${booking.showtime.auditorium.name}"

            val dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(genQRCode(qrContent))
            val uploadResult = cloudinary.uploader().upload(
                dataUri, mapOf(
                    "folder" to "qrcodes",
                    "public_id" to "qr_${booking.id}",
                    "overwrite" to true,
                    "resource_type" to "image"
                )
            )
            ticketRepository.save(
                Ticket(
                    booking = booking,
                    user = booking.user,
                    issuedAt = payTime,
                    qrUrl = uploadResult["secure_url"] as String,
                    used = false
                )
            )
        } catch (e: Exception) {
            log.error("Booking {} đã thanh toán nhưng tạo vé lỗi, webhook gọi lại sẽ tạo bù", booking.id, e)
        }
    }

    fun getPaidSeats(showtimeId: Long): Int {
        return bookingSeatRepository.countPaidSeatsByShowtimeId(showtimeId)
    }

//    fun getAllTicket(userId: Int):
}

data class SeatInfo(
    val row: String, val col: Int
)

@Component
class BookingCode(
    @Value("\${payment.content-prefix:SEVQR}")
    private val prefix: String
) {
    init {
        require(prefix.matches(Regex("[A-Za-z]{2,5}"))) {
            "payment.content-prefix phải có từ 2 đến 5 chữ cái"
        }
    }

    private val regex = Regex(
        "${Regex.escape(prefix)}(\\d{1,12})",
        RegexOption.IGNORE_CASE
    )

    fun of(bookingId: Int): String = "$prefix$bookingId"

    fun parse(content: String?): Int? =
        content?.let { regex.find(it)?.groupValues?.get(1)?.toIntOrNull() }
}

object BookingStatus {
    const val PENDING = 0
    const val PAID = 1
    const val CANCELLED = 2
    const val EXPIRED = 3
}