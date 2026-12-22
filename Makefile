.PHONY: stack clean-demo

stack:
	docker compose up -d postgres mailpit message-queue

clean-demo:
	@if [ "$(CONFIRM)" != "1" ]; then \
		echo "Refusing destructive refresh. Run: make clean-demo CONFIRM=1"; \
		exit 1; \
	fi
	docker compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$$POSTGRES_USER" -d "$$POSTGRES_DB"' < scripts/db/clean-demo.sql
	docker compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$$POSTGRES_USER" -d "$$POSTGRES_DB"' < scripts/db/seed-demo.sql
