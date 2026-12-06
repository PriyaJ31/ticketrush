package com.ticketrush.booking;

import com.ticketrush.common.ConflictException;
import com.ticketrush.notification.BookingConfirmedPayload;
import com.ticketrush.notification.OutboxService;
import com.ticketrush.seat.SeatInfo;
import com.ticketrush.seat.SeatService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database half of a booking, and the part that guarantees no double booking.
 * It does not look at Redis at all, so the guarantee holds even if Redis is wrong or empty.
 *
 * <p>Two independent mechanisms stop two bookings from owning one seat:
 * <ol>
 *   <li>Optimistic locking: the seat UPDATE carries {@code WHERE version = ?}; the loser updates 0 rows.</li>
 *   <li>The UNIQUE (event_id, seat_id) constraint on booking_seats rejects a second row for the same seat.</li>
 * </ol>
 */
@Component
public class BookingWriter {

    private static final Logger log = LoggerFactory.getLogger(BookingWriter.class);

    private final TransactionTemplate transactionTemplate;
    private final SeatService seatService;
    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final OutboxService outboxService;
    private final Clock clock;

    public BookingWriter(TransactionTemplate transactionTemplate, SeatService seatService,
                         BookingRepository bookingRepository, BookingSeatRepository bookingSeatRepository,
                         OutboxService outboxService, Clock clock) {
        this.outboxService = outboxService;
        this.transactionTemplate = transactionTemplate;
        this.seatService = seatService;
        this.bookingRepository = bookingRepository;
        this.bookingSeatRepository = bookingSeatRepository;
        this.clock = clock;
    }

    /**
     * All-or-nothing: either every seat is booked together with the booking row (which records the payment
     * that funded it), or nothing changes.
     */
    public BookingResponse book(Long userId, Long eventId, List<Long> seatIds, Long paymentId) {
        try {
            // TransactionTemplate (not @Transactional) so commit-time failures are thrown inside this try block.
            return transactionTemplate.execute(status -> {
                List<SeatInfo> seats = seatService.markSeatsBooked(eventId, seatIds);
                int total = seats.stream().mapToInt(SeatInfo::priceCents).sum();
                Booking booking = bookingRepository.save(new Booking(userId, eventId, paymentId, total, Instant.now(clock)));
                List<BookingSeat> rows = seats.stream()
                        .map(s -> new BookingSeat(booking.getId(), eventId, s.seatId(), s.priceCents()))
                        .toList();
                bookingSeatRepository.saveAllAndFlush(rows);
                // Same transaction as the booking: the "booking confirmed" event exists if and only if the booking does.
                outboxService.record(OutboxService.BOOKING, booking.getId(), OutboxService.BOOKING_CONFIRMED,
                        new BookingConfirmedPayload(booking.getId(), userId, eventId, paymentId,
                                seats.stream().map(SeatInfo::seatId).toList(), total));
                return BookingResponse.of(booking,
                        seats.stream().map(s -> BookingResponse.item(s, s.priceCents())).toList());
            });
        } catch (ObjectOptimisticLockingFailureException | DataIntegrityViolationException e) {
            // Another booking won the race for at least one seat. Losing is a normal outcome, not an error.
            log.info("Booking lost a race eventId={} seatIds={} userId={} cause={}",
                    eventId, seatIds, userId, e.getClass().getSimpleName());
            throw new ConflictException("One or more seats were just booked by someone else");
        }
    }
}
