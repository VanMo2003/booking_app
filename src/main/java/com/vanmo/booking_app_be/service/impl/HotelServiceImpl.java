package com.vanmo.booking_app_be.service.impl;

import java.time.LocalDate;
import java.util.List;

import jakarta.transaction.Transactional;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.vanmo.booking_app_be.dto.request.HotelCreateRequest;
import com.vanmo.booking_app_be.dto.request.HotelUpdateRequest;
import com.vanmo.booking_app_be.dto.response.*;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Hotel;
import com.vanmo.booking_app_be.entity.HotelChain;
import com.vanmo.booking_app_be.entity.HotelImage;
import com.vanmo.booking_app_be.entity.Room;
import com.vanmo.booking_app_be.entity.enums.HotelStatus;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.entity.enums.RoomStatus;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.*;
import com.vanmo.booking_app_be.repository.*;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.AmenityService;
import com.vanmo.booking_app_be.service.FileStorageService;
import com.vanmo.booking_app_be.service.HotelService;
import com.vanmo.booking_app_be.service.ServiceService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class HotelServiceImpl implements HotelService {

    private final HotelRepository hotelRepository;
    private final AccountRepository accountRepository;
    private final HotelChainRepository hotelChainRepository;
    private final HotelMapper hotelMapper;
    private final ServiceService serviceService;
    private final AmenityService amenityService;
    private final RoomRepository roomRepository;
    private final RoomMapper roomMapper;
    private final ServiceRepository serviceRepository;
    private final AmenityRepository amenityRepository;
    private final ServiceMapper serviceMapper;
    private final AmenityMapper amenityMapper;
    private final FileStorageService fileStorageService;
    private final HotelImageRepository hotelImageRepository;
    private final com.vanmo.booking_app_be.repository.BookingRepository bookingRepository;
    private final com.vanmo.booking_app_be.repository.TourBookingRepository tourBookingRepository;
    private final BookingRoomRepository bookingRoomRepository;
    private final AccessGuard accessGuard;

    @Transactional
    @Override
    public ListHotelResponse create(HotelCreateRequest req, List<MultipartFile> files) {
        accessGuard.requireChainOwner(req.getHotelChainId());

        Account account = accountRepository
                .findById(req.getAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Account not found id=" + req.getAccountId()));
        if (account.getRole() != Role.HOTEL_MANAGER) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Tài khoản được giao phải là tài khoản quản lý cơ sở.");
        }
        // A manager account carries no owner, so any owner could hand a branch to another chain's manager - who then
        // got that chain's bookings, chats and notifications too.
        checkManagerFree(hotelRepository.existsByAccount_IdAndHotelChain_IdNot(account.getId(), req.getHotelChainId()));

        HotelChain hotelChain = hotelChainRepository
                .findById(req.getHotelChainId())
                .orElseThrow(
                        () -> new ResourceNotFoundException("Hotel chain not found with id=" + req.getHotelChainId()));

        Hotel hotel = hotelMapper.toEntity(req);
        hotel.setRating(0.0);
        hotel.setAccount(account);
        hotel.setHotelChain(hotelChain);

        hotel = hotelRepository.save(hotel);

        if (files != null && !files.isEmpty()) {
            List<String> urls =
                    files.stream().map(fileStorageService::uploadHotelImage).toList();

            Hotel finalHotel = hotel;
            List<HotelImage> images = urls.stream()
                    .map(url -> HotelImage.builder()
                            .pathImage(url)
                            .hotel(finalHotel)
                            .build())
                    .toList();

            hotelImageRepository.saveAll(images);

            if (hotel.getPathImage() == null || hotel.getPathImage().isBlank()) {
                hotel.setPathImage(urls.getFirst());
                hotelRepository.save(hotel);
            }
        }

        return hotelMapper.toResponse(hotel);
    }

    @Override
    public ListHotelResponse update(Long id, HotelUpdateRequest req) {
        Hotel hotel = accessGuard.requireBranchManagerEditor(id);
        hotelMapper.updateEntity(hotel, req);
        return hotelMapper.toResponse(hotelRepository.save(hotel));
    }

    @Override
    public HotelDetailResponse getById(Long id, LocalDate checkinDate, LocalDate checkoutDate) {

        Hotel hotel = hotelRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Hotel not found with id=" + id));

        List<ServiceResponse> serviceResponses = serviceRepository.findAllByHotel_Id(id).stream()
                .map(serviceMapper::toResponse)
                .toList();

        List<AmenityResponse> amenityResponses = amenityRepository.findAllByHotel_Id(id).stream()
                .map(amenityMapper::toResponse)
                .toList();

        List<String> hotelImages = hotelImageRepository.findAllByHotel_Id(id).stream()
                .map(HotelImage::getPathImage)
                .toList();

        List<Room> rooms = roomRepository.findAllByHotel_Id(id);

        List<Long> bookedRoomIds = List.of();
        boolean hasDateFilter = (checkinDate != null && checkoutDate != null);

        if (hasDateFilter) {
            // Same rule as the search: checkout on or before checkin booked nothing, so every room read as free.
            RoomServiceImpl.requireStay(checkinDate, checkoutDate);
            bookedRoomIds = bookingRoomRepository.findBookedRoomIds(checkinDate, checkoutDate);
        } else if (checkinDate != null || checkoutDate != null) {
            throw new IllegalArgumentException("Cần chọn cả ngày nhận phòng và ngày trả phòng.");
        }

        List<Long> finalBookedRoomIds = bookedRoomIds;

        List<RoomResponse> roomResponses = rooms.stream()
                .map(room -> {
                    RoomResponse resp = roomMapper.toResponse(room);

                    if (hasDateFilter) {
                        resp.setStatus(calcRoomStatus(room, finalBookedRoomIds));
                    }

                    return resp;
                })
                .toList();

        HotelDetailResponse hotelDetailResponse = hotelMapper.toDetailResponse(hotel);
        hotelDetailResponse.setRooms(roomResponses);
        hotelDetailResponse.setServices(serviceResponses);
        hotelDetailResponse.setAmenities(amenityResponses);
        hotelDetailResponse.setImages(hotelImages);

        return hotelDetailResponse;
    }

    private RoomStatus calcRoomStatus(Room room, List<Long> bookedRoomIds) {
        RoomStatus current = room.getStatus();

        if (current == RoomStatus.MAINTENANCE) return RoomStatus.MAINTENANCE;
        if (current == RoomStatus.OCCUPIED) return RoomStatus.OCCUPIED;

        if (bookedRoomIds.contains(room.getId())) return RoomStatus.BOOKED;

        return RoomStatus.AVAILABLE;
    }

    @Override
    public PageResponse<ListHotelResponse> getAll(int page, int size) {
        Pageable pageable = Paging.of(page, size, Sort.by("onCreate"));
        Page<ListHotelResponse> data = hotelRepository.findAll(pageable).map(this::toResponseFull);
        return PageResponse.from(data);
    }

    @Override
    public List<ListHotelResponse> getAllByCategory(String name) {
        List<Hotel> hotels = hotelRepository.findAllByCategory(name);
        return hotels.stream().map(this::toResponseFull).toList();
    }

    @Override
    public List<String> uploadImages(Long hotelId, List<MultipartFile> files) {
        Hotel hotel = accessGuard.requireBranchManagerEditor(hotelId);

        List<String> urls =
                files.stream().map(fileStorageService::uploadHotelImage).toList();

        List<HotelImage> images = urls.stream()
                .map(url -> HotelImage.builder().pathImage(url).hotel(hotel).build())
                .toList();

        hotelImageRepository.saveAll(images);

        return urls;
    }

    @Override
    public void delete(Long id) {
        Hotel hotel = hotelRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Hotel not found with id=" + id));
        accessGuard.requireChainOwner(hotel.getHotelChain().getId());
        // Bookings are the revenue history and are not deleted with the branch; the database refused it and the
        // owner read "duplicate data". Pausing the branch keeps its history and stops new bookings.
        // Tour orders cascade with the branch, so they count too: their tourAmount is the tour revenue.
        if (bookingRepository.existsByHotel_Id(id) || tourBookingRepository.existsByHotel_Id(id)) {
            throw new IllegalArgumentException(
                    "Cơ sở đã có đơn đặt nên không xoá được - hãy tạm ngừng cơ sở để không nhận đơn mới.");
        }
        hotelRepository.delete(hotel);
    }

    @Override
    public List<ListHotelResponse> searchByDate(LocalDate checkinDate, LocalDate checkoutDate) {
        RoomServiceImpl.requireStay(checkinDate, checkoutDate);
        List<Hotel> hotels = hotelRepository.findAll();
        java.util.Set<Long> bookedRoomIds =
                new java.util.HashSet<>(bookingRoomRepository.findBookedRoomIds(checkinDate, checkoutDate));

        return hotels.stream()
                .map(hotel -> toResponseFullHasStatus(
                        hotel, hasFreeRoom(roomRepository.findAllByHotel_Id(hotel.getId()), bookedRoomIds)))
                .toList();
    }

    static void checkManagerFree(boolean managesAnotherChain) {
        if (managesAnotherChain) {
            throw new AppException(
                    ErrorCode.BAD_REQUEST,
                    "Quản lý này đang điều hành cơ sở của chuỗi khác - hãy chọn quản lý của chuỗi mình.");
        }
    }

    /**
     * A room under maintenance is not free either - the hotel page and booking already refuse it, so a branch whose
     * only unbooked rooms were in maintenance was listed as AVAILABLE and every booking attempt then failed.
     */
    static boolean hasFreeRoom(List<Room> rooms, java.util.Set<Long> bookedRoomIds) {
        return rooms.stream()
                .anyMatch(room -> room.getStatus() != com.vanmo.booking_app_be.entity.enums.RoomStatus.MAINTENANCE
                        && !bookedRoomIds.contains(room.getId()));
    }

    private ListHotelResponse toResponseFull(Hotel hotel) {
        ListHotelResponse listHotelResponse = hotelMapper.toResponse(hotel);
        List<AmenityResponse> amenityResponses = amenityService.getAllByHotel(hotel.getId());
        listHotelResponse.setAmenities(amenityResponses);

        List<ServiceResponse> serviceResponses = serviceService.getAllByHotel(hotel.getId());
        listHotelResponse.setServices(serviceResponses);

        return listHotelResponse;
    }

    private ListHotelResponse toResponseFullHasStatus(Hotel hotel, boolean hasAvailableRoom) {
        ListHotelResponse listHotelResponse = hotelMapper.toResponse(hotel);

        if (!hotel.isActive()) {
            listHotelResponse.setStatus(HotelStatus.INACTIVE);
        } else if (!hasAvailableRoom) {
            listHotelResponse.setStatus(HotelStatus.FULL);
        } else {
            listHotelResponse.setStatus(HotelStatus.AVAILABLE);
        }

        List<AmenityResponse> amenityResponses = amenityService.getAllByHotel(hotel.getId());
        listHotelResponse.setAmenities(amenityResponses);

        List<ServiceResponse> serviceResponses = serviceService.getAllByHotel(hotel.getId());
        listHotelResponse.setServices(serviceResponses);

        return listHotelResponse;
    }
}
