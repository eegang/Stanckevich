-- V003__seed_data.sql
-- Идемпотентное наполнение тестовыми данными (пароль всех демо-учёток: password123, BCrypt cost 10)

INSERT INTO users (id, email, password_hash, full_name, company_name, phone, role, is_active)
VALUES
    (
        '11111111-1111-1111-1111-111111111111',
        'client@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Петров Алексей',
        'ООО "ПромТех"',
        '+7-913-555-0101',
        'client',
        TRUE
    ),
    (
        '22222222-2222-2222-2222-222222222222',
        'manager@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Сидорова Елена',
        NULL,
        '+7-913-555-0102',
        'manager',
        TRUE
    ),
    (
        '33333333-3333-3333-3333-333333333333',
        'tech1@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Иванов Игорь',
        NULL,
        '+7-913-555-0103',
        'technician',
        TRUE
    ),
    (
        '44444444-4444-4444-4444-444444444444',
        'tech2@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Козлов Дмитрий',
        NULL,
        '+7-913-555-0104',
        'technician',
        TRUE
    ),
    (
        '55555555-5555-5555-5555-555555555555',
        'client2@test.com',
        '$2a$10$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W',
        'Смирнов Виктор',
        'АО "СибМаш"',
        '+7-913-555-0105',
        'client',
        TRUE
    )
ON CONFLICT (email) DO NOTHING;

INSERT INTO machines (id, owner_id, serial_number, machine_name, machine_type)
VALUES
    (
        'aaaa1111-1111-1111-1111-111111111111',
        '55555555-5555-5555-5555-555555555555',
        'SN-VM127-042',
        'Фрезерный станок ВМ127',
        'Фрезерный'
    ),
    (
        'aaaa2222-2222-2222-2222-222222222222',
        '55555555-5555-5555-5555-555555555555',
        'SN-2N135-018',
        'Сверлильный станок 2Н135',
        'Сверлильный'
    ),
    (
        'aaaa3333-3333-3333-3333-333333333333',
        '55555555-5555-5555-5555-555555555555',
        NULL,
        'Шлифовальный станок 3Г71',
        'Шлифовальный'
    )
ON CONFLICT (id) DO NOTHING;

INSERT INTO repair_requests (id, client_id, machine_id, assigned_to, contact_person, description, status, internal_notes)
VALUES
    (
        'bbbb1111-1111-1111-1111-111111111111',
        '55555555-5555-5555-5555-555555555555',
        'aaaa1111-1111-1111-1111-111111111111',
        '44444444-4444-4444-4444-444444444444',
        'Смирнов Виктор',
        'Повышенная вибрация шпинделя при фрезеровании на высоких оборотах',
        'in_progress',
        'Проверить биение шпинделя и подшипники'
    ),
    (
        'bbbb2222-2222-2222-2222-222222222222',
        '55555555-5555-5555-5555-555555555555',
        'aaaa2222-2222-2222-2222-222222222222',
        '44444444-4444-4444-4444-444444444444',
        'Смирнов Виктор',
        'Течь масла из коробки подач',
        'paused',
        'Заказан сальник 45x65x10'
    ),
    (
        'bbbb3333-3333-3333-3333-333333333333',
        '55555555-5555-5555-5555-555555555555',
        'aaaa3333-3333-3333-3333-333333333333',
        NULL,
        'Смирнов Виктор',
        'Плановое ТО магнитной плиты и гидросистемы',
        'new',
        NULL
    )
ON CONFLICT (id) DO NOTHING;

INSERT INTO comments (id, request_id, author_id, body, is_internal)
VALUES
    (
        'cccc1111-1111-1111-1111-111111111111',
        'bbbb1111-1111-1111-1111-111111111111',
        '44444444-4444-4444-4444-444444444444',
        'Первичный осмотр выполнен, приступили к разборке узла.',
        FALSE
    ),
    (
        'cccc2222-2222-2222-2222-222222222222',
        'bbbb2222-2222-2222-2222-222222222222',
        '44444444-4444-4444-4444-444444444444',
        'Внутренняя заметка: согласовать замену манжеты со складом.',
        TRUE
    )
ON CONFLICT (id) DO NOTHING;

INSERT INTO attachments (id, request_id, file_name, file_type, file_size, url)
VALUES
    (
        'dddd1111-1111-1111-1111-111111111111',
        'bbbb1111-1111-1111-1111-111111111111',
        'spindle_defect.png',
        'image/png',
        245760,
        '/uploads/demo-spindle-defect.png'
    )
ON CONFLICT (id) DO NOTHING;

INSERT INTO audit_logs (id, request_id, performed_by, action, old_status, new_status, old_value, new_value, comment)
VALUES
    (
        'eeee1111-1111-1111-1111-111111111111',
        'bbbb1111-1111-1111-1111-111111111111',
        '22222222-2222-2222-2222-222222222222',
        'assigned',
        'new',
        'in_progress',
        '{"assigned_to": null}',
        '{"assigned_to": "44444444-4444-4444-4444-444444444444"}',
        NULL
    ),
    (
        'eeee2222-2222-2222-2222-222222222222',
        'bbbb2222-2222-2222-2222-222222222222',
        '44444444-4444-4444-4444-444444444444',
        'status_change',
        'in_progress',
        'paused',
        NULL,
        NULL,
        'Ожидаем поставку сальника'
    ),
    (
        'eeee3333-3333-3333-3333-333333333333',
        'bbbb1111-1111-1111-1111-111111111111',
        '44444444-4444-4444-4444-444444444444',
        'comment_added',
        NULL,
        NULL,
        NULL,
        NULL,
        NULL
    )
ON CONFLICT (id) DO NOTHING;

INSERT INTO notifications (id, user_id, request_id, type, title, message, is_read)
VALUES
    (
        'ffff1111-1111-1111-1111-111111111111',
        '44444444-4444-4444-4444-444444444444',
        'bbbb1111-1111-1111-1111-111111111111',
        'technician_assigned',
        'Назначена новая заявка',
        'Вам назначена заявка на станок «Фрезерный станок ВМ127»',
        TRUE
    ),
    (
        'ffff2222-2222-2222-2222-222222222222',
        '55555555-5555-5555-5555-555555555555',
        'bbbb2222-2222-2222-2222-222222222222',
        'status_changed',
        'Статус заявки изменён',
        'Заявка по станку «Сверлильный станок 2Н135» переведена в статус paused',
        FALSE
    ),
    (
        'ffff3333-3333-3333-3333-333333333333',
        '22222222-2222-2222-2222-222222222222',
        'bbbb3333-3333-3333-3333-333333333333',
        'request_created',
        'Новая заявка',
        'Смирнов Виктор создал заявку на станок «Шлифовальный станок 3Г71»',
        FALSE
    )
ON CONFLICT (id) DO NOTHING;
