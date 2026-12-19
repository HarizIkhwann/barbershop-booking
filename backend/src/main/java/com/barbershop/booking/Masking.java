package com.barbershop.booking;

/** What the public demo shows of a customer: enough to tell visits apart, not enough to identify anyone. */
final class Masking {

	private Masking() {
	}

	/** "Aina binti Rahman" becomes "Aina R." */
	static String shortName(String name) {
		String[] words = name.strip().split("\\s+");
		return words.length == 1 ? words[0]
				: words[0] + " " + words[words.length - 1].substring(0, words[words.length - 1].offsetByCodePoints(0, 1))
						+ ".";
	}

	static String lastDigits(String phone) {
		String digits = phone.replaceAll("\\D", "");
		return "•••••••" + digits.substring(Math.max(0, digits.length() - 3));
	}

}
