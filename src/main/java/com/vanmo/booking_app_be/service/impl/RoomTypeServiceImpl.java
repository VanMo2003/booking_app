package com.vanmo.booking_app_be.service.impl;

import java.util.List;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.RoomTypeCreateRequest;
import com.vanmo.booking_app_be.dto.request.RoomTypeUpdateRequest;
import com.vanmo.booking_app_be.dto.response.RoomTypeResponse;
import com.vanmo.booking_app_be.entity.RoomType;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.RoomTypeMapper;
import com.vanmo.booking_app_be.repository.RoomTypeRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.RoomTypeService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class RoomTypeServiceImpl implements RoomTypeService {
    // The catalog is shared by every hotel and "managed by admins" - but nothing checked it, so any signed-in
    // account, a guest included, could create, rename or delete a room type or a position for everyone.
    private final AccessGuard accessGuard;

    private final RoomTypeRepository roomTypeRepository;
    private final RoomTypeMapper roomTypeMapper;
    private final com.vanmo.booking_app_be.repository.RoomRepository roomRepository;

    @Override
    public RoomTypeResponse create(RoomTypeCreateRequest req) {
        accessGuard.requireAdmin();
        RoomType entity = roomTypeMapper.toEntity(req);
        return roomTypeMapper.toResponse(roomTypeRepository.save(entity));
    }

    @Override
    public RoomTypeResponse update(Long id, RoomTypeUpdateRequest req) {
        accessGuard.requireAdmin();
        RoomType entity = roomTypeRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("RoomType not found id=" + id));
        roomTypeMapper.updateEntity(entity, req);
        return roomTypeMapper.toResponse(roomTypeRepository.save(entity));
    }

    @Override
    public RoomTypeResponse getById(Long id) {
        RoomType entity = roomTypeRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("RoomType not found id=" + id));
        return roomTypeMapper.toResponse(entity);
    }

    @Override
    public List<RoomTypeResponse> getAll() {
        List<RoomTypeResponse> romRoomTypeResponses = roomTypeRepository.findAll().stream()
                .map(roomTypeMapper::toResponse)
                .toList();
        return romRoomTypeResponses;
    }

    @Override
    public void delete(Long id) {
        accessGuard.requireAdmin();
        RoomType entity = roomTypeRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("RoomType not found id=" + id));
        // Shared by every hotel: a type still on someone's rooms reached the foreign key and came back as 409
        // "duplicate data", which told the admin nothing.
        checkUnused(roomRepository.existsByRoomType_Id(id));
        roomTypeRepository.delete(entity);
    }

    static void checkUnused(boolean usedByRooms) {
        if (usedByRooms) {
            throw new IllegalStateException(
                    "Loại phòng này đang được dùng cho phòng của một số cơ sở - đổi loại của các phòng đó trước khi xoá.");
        }
    }
}
