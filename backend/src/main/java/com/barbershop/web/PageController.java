package com.barbershop.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Addresses that the React page handles itself. */
@Controller
class PageController {

	@GetMapping({ "/booking/success", "/booking/cancelled", "/manage/{token}" })
	String page() {
		return "forward:/index.html";
	}

}
