package com.prakhar.tomato.riders;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface RiderProfileRepository extends JpaRepository<RiderProfile, UUID> {
}
