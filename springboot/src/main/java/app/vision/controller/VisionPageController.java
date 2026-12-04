package app.vision.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class VisionPageController {

	@GetMapping("/vision")
	public String vision() {
		return "vision";
	}
}
