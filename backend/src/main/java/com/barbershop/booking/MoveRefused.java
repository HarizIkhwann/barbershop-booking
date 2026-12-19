package com.barbershop.booking;

/** Why a booking cannot be moved. The code is what the page reads. */
class MoveRefused extends RuntimeException {

	private final String code;

	MoveRefused(String code) {
		super(code);
		this.code = code;
	}

	String code() {
		return code;
	}

}
