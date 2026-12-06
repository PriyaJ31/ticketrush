package com.ticketrush.seat;

import com.ticketrush.common.ConflictException;
import com.ticketrush.common.NotFoundException;
import com.ticketrush.event.EventService;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class SeatService {

    private static final Comparator<SeatInfo> BY_ROW_THEN_NUMBER =
            Comparator.comparing(SeatInfo::row).thenComparingInt(SeatInfo::number);

    private final SeatRepository seatRepository;
    private final SeatHoldRepository seatHoldRepository;
    private final EventService eventService;

    public SeatService(SeatRepository seatRepository, SeatHoldRepository seatHoldRepository,
                       EventService eventService) {
        this.seatRepository = seatRepository;
        this.seatHoldRepository = seatHoldRepository;
        this.eventService = eventService;
    }

    /** The seat map: Postgres says AVAILABLE/BOOKED; any Redis hold turns an available seat into HELD. */
    public List<SeatResponse> listSeats(Long eventId) {
        eventService.getEvent(eventId); // 404 if the event does not exist
        List<Seat> seats = seatRepository.findByEventIdOrderByRowLabelAscSeatNumberAsc(eventId);
        Map<Long, Long> holders = seatHoldRepository.findHolders(eventId, seats.stream().map(Seat::getId).toList());
        return seats.stream()
                .map(seat -> SeatResponse.from(seat, availabilityOf(seat, holders)))
                .toList();
    }

    private static SeatAvailability availabilityOf(Seat seat, Map<Long, Long> holders) {
        if (seat.getStatus() == SeatStatus.BOOKED) {
            return SeatAvailability.BOOKED; // the database always wins over Redis
        }
        return holders.containsKey(seat.getId()) ? SeatAvailability.HELD : SeatAvailability.AVAILABLE;
    }

    /**
     * Checks that every seat exists for this event and is not already booked, and returns them with prices.
     * Used before charging, so nobody pays for a seat that is already gone. The booking transaction repeats
     * this check authoritatively; this one only avoids a pointless charge and refund.
     */
    public List<SeatInfo> requireAvailableSeats(Long eventId, List<Long> seatIds) {
        List<Seat> seats = seatRepository.findAllById(seatIds);
        if (seats.size() != seatIds.size() || seats.stream().anyMatch(s -> !s.getEventId().equals(eventId))) {
            throw new NotFoundException("One or more seats do not exist for event " + eventId);
        }
        List<Long> booked = seats.stream().filter(s -> s.getStatus() == SeatStatus.BOOKED).map(Seat::getId).toList();
        if (!booked.isEmpty()) {
            throw new ConflictException("Seats already booked: " + booked);
        }
        return seats.stream().map(SeatInfo::from).sorted(BY_ROW_THEN_NUMBER).toList();
    }

    /** Row, number and current price for the given seats, keyed by seat id. */
    public Map<Long, SeatInfo> describe(Collection<Long> seatIds) {
        return seatRepository.findAllById(seatIds).stream()
                .map(SeatInfo::from)
                .collect(Collectors.toMap(SeatInfo::seatId, Function.identity()));
    }

    /**
     * Marks seats BOOKED. MANDATORY: must run inside the booking transaction, so the status change and the
     * booking rows commit or roll back together. Flushing here makes Hibernate run
     * {@code UPDATE seats ... WHERE id=? AND version=?}; if another transaction changed the seat since we
     * loaded it, zero rows match and an optimistic-locking exception aborts the whole booking.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<SeatInfo> markSeatsBooked(Long eventId, List<Long> seatIds) {
        List<Seat> seats = seatRepository.findAllById(seatIds);
        if (seats.size() != seatIds.size() || seats.stream().anyMatch(s -> !s.getEventId().equals(eventId))) {
            throw new NotFoundException("One or more seats do not exist for event " + eventId);
        }
        List<Long> alreadyBooked = seats.stream()
                .filter(s -> s.getStatus() == SeatStatus.BOOKED)
                .map(Seat::getId)
                .toList();
        if (!alreadyBooked.isEmpty()) {
            throw new ConflictException("Seats already booked: " + alreadyBooked);
        }
        seats.forEach(Seat::markBooked);
        seatRepository.flush();
        return seats.stream().map(SeatInfo::from).sorted(BY_ROW_THEN_NUMBER).toList();
    }
}
