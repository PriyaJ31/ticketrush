package com.ticketrush.booking;

import com.ticketrush.common.BadRequestException;
import com.ticketrush.event.EventService;
import com.ticketrush.seat.SeatHoldService;
import com.ticketrush.seat.SeatInfo;
import com.ticketrush.seat.SeatService;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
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
    private final BookingWriter bookingWriter;
    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;

    public BookingService(EventService eventService, SeatHoldService seatHoldService, SeatService seatService,
                          BookingWriter bookingWriter, BookingRepository bookingRepository,
                          BookingSeatRepository bookingSeatRepository) {
        this.eventService = eventService;
        this.seatHoldService = seatHoldService;
        this.seatService = seatService;
        this.bookingWriter = bookingWriter;
        this.bookingRepository = bookingRepository;
        this.bookingSeatRepository = bookingSeatRepository;
    }

    /**
     * Not transactional on purpose: the Redis hold check and release happen outside the database transaction,
     * which is opened only inside {@link BookingWriter#book} and kept as short as possible.
     */
    public BookingResponse createBooking(Long userId, BookingRequest request) {
        List<Long> seatIds = request.seatIds();
        if (new HashSet<>(seatIds).size() != seatIds.size()) {
            throw new BadRequestException("seatIds must not contain duplicates");
        }
        eventService.getEvent(request.eventId()); // 404 if the event does not exist

        // Cheap pre-check: you must still hold every seat. The database below remains the final authority.
        seatHoldService.requireHeldBy(userId, request.eventId(), seatIds);

        BookingResponse booking = bookingWriter.book(userId, request.eventId(), seatIds);
        seatHoldService.releaseAll(userId, request.eventId(), seatIds);
        log.info("Booking confirmed bookingId={} userId={} eventId={} seats={}",
                booking.id(), userId, request.eventId(), seatIds.size());
        return booking;
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> listMine(Long userId) {
        List<Booking> bookings = bookingRepository.findByUserIdOrderByCreatedAtDesc(userId);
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
                        .sorted(java.util.Comparator.comparing(BookingResponse.Item::row)
                                .thenComparingInt(BookingResponse.Item::number))
                        .toList()))
                .toList();
    }
}
