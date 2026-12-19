package com.barbershop.catalog;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface ShopServiceRepository extends JpaRepository<ShopService, Long> {

	List<ShopService> findByActiveTrueOrderById();

	/** Active services first, then the ones that are off. */
	List<ShopService> findAllByOrderByActiveDescIdAsc();

	boolean existsByNameIgnoreCase(String name);

	boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);

	long countByActiveTrue();

}
