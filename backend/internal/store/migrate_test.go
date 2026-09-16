package store

import "testing"

func TestMigrationsAreOrderedAndWellFormed(t *testing.T) {
	migrations, err := LoadMigrations()
	if err != nil {
		t.Fatalf("load migrations: %v", err)
	}
	if len(migrations) == 0 {
		t.Fatal("no migrations were embedded")
	}

	for i, migration := range migrations {
		if migration.Version <= 0 {
			t.Errorf("migration %q has a non-positive version", migration.Name)
		}
		if migration.SQL == "" {
			t.Errorf("migration %d (%s) is empty", migration.Version, migration.Name)
		}
		if i > 0 && migrations[i-1].Version >= migration.Version {
			t.Errorf("migrations are out of order at %d", migration.Version)
		}
	}
}

func TestFirstMigrationCreatesTheCoreTables(t *testing.T) {
	migrations, err := LoadMigrations()
	if err != nil {
		t.Fatalf("load migrations: %v", err)
	}

	first := migrations[0]
	for _, table := range []string{"users", "memories", "usage_records"} {
		if !contains(first.SQL, table) {
			t.Errorf("migration 0001 should create %q", table)
		}
	}
}

// Migrations must never quietly destroy user data (master instruction §76).
func TestNoMigrationDropsData(t *testing.T) {
	migrations, err := LoadMigrations()
	if err != nil {
		t.Fatalf("load migrations: %v", err)
	}

	for _, migration := range migrations {
		for _, forbidden := range []string{"DROP TABLE", "DROP COLUMN", "TRUNCATE"} {
			if contains(migration.SQL, forbidden) {
				t.Errorf("migration %d (%s) contains %q; destructive changes need review and a backup",
					migration.Version, migration.Name, forbidden)
			}
		}
	}
}

func contains(haystack, needle string) bool {
	return len(haystack) >= len(needle) && indexOf(haystack, needle) >= 0
}

func indexOf(haystack, needle string) int {
	for i := 0; i+len(needle) <= len(haystack); i++ {
		if haystack[i:i+len(needle)] == needle {
			return i
		}
	}
	return -1
}
