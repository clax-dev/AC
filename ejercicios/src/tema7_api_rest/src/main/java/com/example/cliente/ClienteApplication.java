package com.example.cliente;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.elasticsearch.repository.config.EnableElasticsearchRepositories;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
// para que JPA sepa donde buscar, diferenciamos sql de elastic.
@EnableJpaRepositories(basePackages = "com.example.cliente.repositories.sql")
@EnableElasticsearchRepositories(basePackages = "com.example.cliente.repositories.elastic")
public class ClienteApplication {

	public static void main(String[] args) {
		SpringApplication.run(ClienteApplication.class, args);
	}

}
