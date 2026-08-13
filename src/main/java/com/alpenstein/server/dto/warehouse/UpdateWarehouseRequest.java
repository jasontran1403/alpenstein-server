package com.alpenstein.server.dto.warehouse;

import com.alpenstein.server.entity.Warehouse;
import lombok.Data;

@Data
public class UpdateWarehouseRequest {
    private String name;
    private String address;
    private Warehouse.WarehouseType type;
    private Boolean active;
}
