package com.ticketrush.booking;

import com.ticketrush.common.AppMetrics;
import com.ticketrush.common.BadRequestException;
import com.ticketrush.common.ConflictException;
import com.ticketrush.common.NotFoundException;
import com.ticketrush.event.EventService;
import com.ticketrush.payment.IdempotencyService;
import com.ticketrush.payment.IdempotentResult;
import com.ticketrush.payment.PaymentDeclinedException;
import com.ticketrush.payment.PaymentService;
import com.ticketrush.payment.PaymentStatus;
import com.ticketrush.payment.PaymentSummary;
import com.ticketrush.seat.SeatHoldService;
import com.ticketrush.seat.SeatInfo;
import com.ticketrush.seat.SeatUpdatePublisher;
import com.ticketrush.seat.SeatService;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private final EventService eventService;
    private final SeatHoldService seatHoldService;
    private final SeatService seatService;
    private final PaymentService paymentService;
    private final IdempotencyService idempotencyService;
    private final BookingWriter bookingWriter;
    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final SeatUpdatePublisher seatUpdatePublisher;
    private final AppMetrics metrics;

    public BookingService(EventService eventService, SeatHoldService seatHoldService, SeatService seatService,
                          PaymentService paymentService, IdempotencyService idempotencyService,
                          BookingWriter bookingWriter, BookingRepository bookingRepository,
                          BookingSeatRepository bookingSeatRepository, SeatUpdatePublisher seatUpdatePublisher,
                          AppMetrics metrics) {
        this.metrics = metrics;
        this.seatUpdatePublisher = seatUpdatePublisher;
        this.eventService = eventService;
        this.seatHoldService = seatHoldService;
        this.seatService = seatService;
        this.paymentService = paymentService;
        this.idempotencyService = idempotencyService;
        this.bookingWriter = bookingWriter;
        this.bookingRepository = bookingRepository;
        this.bookingSeatRepository = bookingSeatRepository;
    }

    /**
     * Pays for and confirms a booking. Safe to retry: repeating the call with the same Idempotency-Key never
     * charges or books twice. Not transactional: Redis calls and the payment-provider call must not run inside
     * a database transaction; the only transaction is the short one inside {@link BookingWriter#book}.
     */
    public IdempotentResult<BookingResponse> createBooking(Long userId, String idempotencyKey,
                                                           BookingRequest request) {
        List<Long> seatIds = request.seatIds();
        if (new HashSet<>(seatIds).size() != seatIds.size()) {
            throw new BadRequestException("seatIds must not contain duplicates");
        }
        String requestHash = IdempotencyService.hash(request.fingerprint());
        IdempotentResult<BookingResponse> result = idempotencyService.execute(userId, idempotencyKey, requestHash,
                BookingResponse.class, 201, () -> placeBooking(userId, idempotencyKey, request));
        if (result.replayed()) {
            metrics.booking(AppMetrics.Booking.REPLAYED);
        }
        return result;
    }

    private BookingResponse placeBooking(Long userId, String idempotencyKey, BookingRequest request) {
        Optional<PaymentSummary> earlier = paymentService.find(userId, idempotencyKey);
        PaymentSummary payment;
        if (earlier.isPresent()) {
            // An earlier attempt already got as far as payment. If it also produced a booking, that is the answer.
            Optional<Booking> done = bookingRepository.findByPaymentId(earlier.get().id());
            if (done.isPresent()) {
                return toResponses(List.of(done.get())).get(0);
            }
            // Otherwise resume. The hold check is skipped on purpose: after a provider timeout the hold may have
            // expired although money moved, and the database (not the hold) decides whether the seats are free.
            payment = paymentService.charge(userId, idempotencyKey, earlier.get().amountCents(),
                    request.paymentMethod());
        } else {
            eventService.getEvent(request.eventId()); // 404 if the event does not exist
            seatHoldService.requireHeldBy(userId, request.eventId(), request.seatIds());
            List<SeatInfo> seats = seatService.requireAvailableSeats(request.eventId(), request.seatIds());
            int total = seats.stream().mapToInt(SeatInfo::priceCents).sum(); // priced by the server, never the client
            payment = paymentService.charge(userId, idempotencyKey, total, request.paymentMethod());
        }
        return confirm(userId, request, payment);
    }

    private BookingResponse confirm(Long userId, BookingRequest request, PaymentSummary payment) {
        switch (payment.status()) {
            case SUCCEEDED -> { }
            case DECLINED -> throw new PaymentDeclinedException(payment.failureReason());
            default -> throw new SeatsLostAfterPaymentException(payment.status()); // already refunded earlier
        }
        try {
            BookingResponse booking = bookingWriter.book(userId, request.eventId(), request.seatIds(), payment.id());
            seatHoldService.releaseAll(userId, request.eventId(), request.seatIds());
            seatUpdatePublisher.booked(request.eventId(), request.seatIds());
            metrics.booking(AppMetrics.Booking.CONFIRMED);
            log.info("Booking confirmed bookingId={} userId={} paymentId={} seats={}",
                    booking.id(), userId, payment.id(), request.seatIds().size());
            return booking;
        } catch (ConflictException | NotFoundException e) {
            // Paid, but the seats are no longer ours (for example our hold expired while paying and someone
            // else booked them). Give the money back. Other failures (database down...) are NOT refunded here:
            // the payment stays SUCCEEDED and a retry with the same key completes the booking.
            PaymentStatus refund = paymentService.refund(payment.id());
            metrics.booking(AppMetrics.Booking.LOST_AFTER_PAYMENT);
            log.warn("Seats lost after payment userId={} paymentId={} refund={}", userId, payment.id(), refund);
            throw new SeatsLostAfterPaymentException(refund);
        }
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> listMine(Long userId) {
        return toResponses(bookingRepository.findByUserIdOrderByCreatedAtDesc(userId));
    }

    private List<BookingResponse> toResponses(List<Booking> bookings) {
        if (bookings.isEmpty()) {
            return List.of();
        }
        List<BookingSeat> rows = bookingSeatRepository.findByBookingIdIn(bookings.stream().map(Booking::getId).toList());
        Map<Long, SeatInfo> seatInfo = seatService.describe(rows.stream().map(BookingSeat::getSeatId).toList());
        Map<Long, List<BookingSeat>> rowsByBooking = rows.stream()
                .collect(Collectors.groupingBy(BookingSeat::getBookingId));
        return bookings.stream()
                .map(b -> BookingResponse.of(b, rowsByBooking.getOrDefault(b.getId(), List.of()).stream()
                        .map(r -> BookingResponse.item(seatInfo.get(r.getSeatId()), r.getPriceCents()))
                        .sorted(Comparator.comparing(BookingResponse.Item::row)
                                .thenComparingInt(BookingResponse.Item::number))
                        .toList()))
                .toList();
    }
}
