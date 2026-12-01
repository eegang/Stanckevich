-- Demo users matching backend/init_db.py (password: password123, BCrypt cost 10)
INSERT INTO users (id, email, password_hash, full_name, company_name, role, is_active)
VALUES
    (
        '11111111-1111-1111-1111-111111111111',
        'client@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Петров Алексей',
        'ООО "ПромТех"',
        'client',
        TRUE
    ),
    (
        '22222222-2222-2222-2222-222222222222',
        'manager@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Сидорова Елена',
        NULL,
        'manager',
        TRUE
    ),
    (
        '33333333-3333-3333-3333-333333333333',
        'tech1@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Иванов Игорь',
        NULL,
        'technician',
        TRUE
    ),
    (
        '44444444-4444-4444-4444-444444444444',
        'tech2@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Козлов Дмитрий',
        NULL,
        'technician',
        TRUE
    )
ON CONFLICT (email) DO NOTHING;
