package com.ammar.maintenix.property;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface PropertyRepository extends JpaRepository<Property, UUID> {
    java.util.List<Property> findAllByActiveTrue();
}
