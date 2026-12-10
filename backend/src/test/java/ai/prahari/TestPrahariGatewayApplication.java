package ai.prahari;

import org.springframework.boot.SpringApplication;

public class TestPrahariGatewayApplication {

	public static void main(String[] args) {
		SpringApplication.from(PrahariGatewayApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
