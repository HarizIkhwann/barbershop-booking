package com.barbershop.catalog;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface BarberRepository extends JpaRepository<Barber, Long> {

	List<Barber> findByActiveTrueOrderById();

}
