package com.vanmo.booking_app_be.service.impl;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.vanmo.booking_app_be.dto.request.RoomCreateRequest;
import com.vanmo.booking_app_be.dto.request.RoomUpdateRequest;
import com.vanmo.booking_app_be.dto.response.AmenityResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.dto.response.RoomDetailResponse;
import com.vanmo.booking_app_be.dto.response.RoomResponse;
import com.vanmo.booking_app_be.entity.*;
import com.vanmo.booking_app_be.entity.enums.RoomStatus;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.AmenityMapper;
import com.vanmo.booking_app_be.mapper.RoomMapper;
import com.vanmo.booking_app_be.repository.*;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.FileStorageService;
import com.vanmo.booking_app_be.service.RoomService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class RoomServiceImpl implements RoomService {

    private final RoomRepository roomRepository;
    private final HotelRepository hotelRepository;
    private final RoomTypeRepository roomTypeRepository;
    private final RoomMapper roomMapper;
    private final RoomAmenityRepository roomAmenityRepository;
    private final AmenityMapper amenityMapper;
    private final FileStorageService fileStorageService;
    private final RoomImageRepository roomImageRepository;
    private final BookingRoomRepository bookingRoomRepository;
    private final AccessGuard accessGuard;

    @Override
    public RoomResponse create(RoomCreateRequest req) {
        Hotel hotel = accessGuard.requireBranchEditor(req.getHotelId());

        if (roomRepository.existsByHotelAndRoomNumber(hotel, req.getRoomNumber())) {
            // Was a 404 "not found" for a number that very much exists.
            throw new IllegalArgumentException("Cơ sở đã có phòng số " + req.getRoomNumber() + ".");
        }

        RoomType roomType = roomTypeRepository
                .findById(req.getRoomTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("RoomType not found id=" + req.getRoomTypeId()));

        Room room = roomMapper.toEntity(req);
        room.setHotel(hotel);
        room.setRoomType(roomType);

        return roomMapper.toResponse(roomRepository.save(room));
    }

    @Override
    public RoomResponse update(Long id, RoomUpdateRequest req) {
        Room room =
                roomRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Room not found id=" + id));
        accessGuard.requireBranchEditor(room.getHotel().getId());

        RoomType roomType = roomTypeRepository
                .findById(req.getRoomTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("RoomType not found id=" + req.getRoomTypeId()));

        // Renaming onto another room's number was not checked: the chat assistant books rooms by number and takes
        // the first match, so two rooms "101" meant one of them could be booked in the other's place.
        if (req.getRoomNumber() != null
                && !req.getRoomNumber().equalsIgnoreCase(room.getRoomNumber())
                && roomRepository.existsByHotelAndRoomNumber(room.getHotel(), req.getRoomNumber())) {
            throw new IllegalArgumentException("Cơ sở đã có phòng số " + req.getRoomNumber() + ".");
        }
        roomMapper.updateEntity(room, req);
        room.setRoomType(roomType);

        return roomMapper.toResponse(roomRepository.save(room));
    }

    @Override
    public RoomDetailResponse getById(Long id) {
        List<AmenityResponse> amenityResponses = roomAmenityRepository.findAllByRoomId(id).stream()
                .map(roomAmenity -> amenityMapper.toResponse(roomAmenity.getAmenity()))
                .toList();
        List<String> roomImages = roomImageRepository.findAllByRoom_Id(id).stream()
                .map(RoomImage::getPathImage)
                .toList();

        Room room =
                roomRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Room not found id=" + id));

        RoomDetailResponse roomDetailResponse = roomMapper.toDetailResponse(room);
        roomDetailResponse.setAmenities(amenityResponses);
        roomDetailResponse.setImages(roomImages);

        return roomDetailResponse;
    }

    @Override
    public PageResponse<RoomResponse> getAllByHotel(Long hotelId, int page, int size) {
        Pageable pageable = Paging.of(page, size, Sort.by("onCreate"));
        Page<RoomResponse> data =
                roomRepository.findByHotelId(hotelId, pageable).map(roomMapper::toResponse);
        return PageResponse.from(data);
    }

    @Override
    public List<String> uploadImages(Long roomId, List<MultipartFile> files) {
        Room room = roomRepository
                .findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found with id=" + roomId));
        accessGuard.requireBranchEditor(room.getHotel().getId());

        List<String> urls =
                files.stream().map(fileStorageService::uploadHotelImage).toList();

        List<RoomImage> images = urls.stream()
                .map(url -> RoomImage.builder().pathImage(url).room(room).build())
                .toList();

        roomImageRepository.saveAll(images);

        // First photo for this room also becomes its list-thumbnail, same convention as Hotel.pathImage.
        if ((room.getPathImage() == null || room.getPathImage().isBlank()) && !urls.isEmpty()) {
            room.setPathImage(urls.getFirst());
            roomRepository.save(room);
        }
        return urls;
    }

    @Override
    public void delete(Long id) {
        Room room =
                roomRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Room not found id=" + id));
        accessGuard.requireBranchManagerEditor(room.getHotel().getId());
        // A room that was ever booked is part of the revenue history; deleting it hit the foreign key and answered
        // 409 "duplicate data". Maintenance takes it off sale and keeps the history.
        if (bookingRoomRepository.existsByRoom_Id(id)) {
            throw new IllegalArgumentException(
                    "Phòng đã có đơn đặt nên không xoá được - hãy chuyển phòng sang bảo trì để ngừng bán.");
        }
        roomRepository.delete(room);
    }

    @Override
    public List<RoomResponse> getRoomsByDate(Long hotelId, LocalDate checkinDate, LocalDate checkoutDate) {
        requireStay(checkinDate, checkoutDate);
        List<Room> rooms = roomRepository.findAllByHotel_Id(hotelId);

        List<Long> bookedRoomIds = bookingRoomRepository.findBookedRoomIds(checkinDate, checkoutDate);

        return rooms.stream()
                .map(room -> {
                    // The date's status goes on the response only. It used to be written onto the managed Room
                    // entity - BOOKED, or AVAILABLE over whatever was stored - one flush away from the database.
                    RoomResponse response = roomMapper.toResponse(room);
                    response.setStatus(statusOn(room.getStatus(), bookedRoomIds.contains(room.getId())));
                    return response;
                })
                .toList();
    }

    /**
     * A checkout on or before the check-in overlaps no booking, so every room came back free - a search that
     * promised rooms the booking screen would then refuse.
     */
    static void requireStay(LocalDate checkin, LocalDate checkout) {
        if (checkin == null || checkout == null || !checkout.isAfter(checkin)) {
            throw new IllegalArgumentException("Ngày trả phòng phải sau ngày nhận phòng.");
        }
    }

    static RoomStatus statusOn(RoomStatus stored, boolean booked) {
        if (stored == RoomStatus.MAINTENANCE) {
            return RoomStatus.MAINTENANCE;
        }
        return booked ? RoomStatus.BOOKED : RoomStatus.AVAILABLE;
    }
}
