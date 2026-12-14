package com.barbershop.email;

public interface EmailSender {

	void send(String to, String subject, String body);

}
