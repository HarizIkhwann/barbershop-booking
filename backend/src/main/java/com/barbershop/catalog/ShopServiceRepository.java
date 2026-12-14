package com.barbershop.catalog;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface ShopServiceRepository extends JpaRepository<ShopService, Long> {

	List<ShopService> findByActiveTrueOrderById();

}
