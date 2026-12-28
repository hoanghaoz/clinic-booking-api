-- Demo data for LOCAL development only. Never run this against a shared or production database:
-- every account below uses the same published password.
--
-- Usage (from the repository root, with the compose Postgres running and migrations applied):
--   docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < scripts/db/seed-demo.sql
--
-- The script only inserts or refreshes canonical demo rows; it never deletes data. Re-running it
-- does not add duplicate demo rows. Doctor schedules cover today through today + 30 days, so run it
-- again later to extend the window.

\set ON_ERROR_STOP on
\set demo_password 'Demo@12345'

begin;

create extension if not exists pgcrypto;

-- Accounts -----------------------------------------------------------------------------------

insert into users (public_id, username, email, password_hashed, role, status, email_verified_at)
select gen_random_uuid(), v.username, v.username || '@example.com',
       crypt(:'demo_password', gen_salt('bf', 10)), v.role, 'ACTIVE', now()
from (values
  ('demo_admin', 'ADMIN'),
  ('demo_bs01', 'DOCTOR'), ('demo_bs02', 'DOCTOR'), ('demo_bs03', 'DOCTOR'),
  ('demo_bs04', 'DOCTOR'), ('demo_bs05', 'DOCTOR'), ('demo_bs06', 'DOCTOR'),
  ('demo_bs07', 'DOCTOR'), ('demo_bs08', 'DOCTOR'), ('demo_bs09', 'DOCTOR'),
  ('demo_bs10', 'DOCTOR'),
  ('demo_bn01', 'PATIENT'), ('demo_bn02', 'PATIENT'), ('demo_bn03', 'PATIENT'),
  ('demo_bn04', 'PATIENT'), ('demo_bn05', 'PATIENT'), ('demo_bn06', 'PATIENT')
) as v(username, role)
on conflict do nothing;

-- Medical staff accounts --------------------------------------------------------------------

insert into users (public_id, username, email, password_hashed, role, status, email_verified_at)
select gen_random_uuid(), v.username, v.username || '@example.com',
       crypt(:'demo_password', gen_salt('bf', 10)), 'MEDICAL_STAFF', 'ACTIVE', now()
from (values
  ('demo_lt01'),
  ('demo_lt02'),
  ('demo_lt03')
) as v(username)
on conflict do nothing;

insert into staffs (public_id, user_id, name, status)
select gen_random_uuid(), u.id, v.name, 'WORKING'
from (values
  ('demo_lt01', 'Nguyễn Thị Mai'),
  ('demo_lt02', 'Trần Quốc Hùng'),
  ('demo_lt03', 'Lê Hồng Phúc')
) as v(username, name)
join users u on u.username = v.username
on conflict (user_id) do update set
  name = excluded.name,
  status = excluded.status,
  updated_at = now();

-- Clinics and rooms --------------------------------------------------------------------------

insert into clinics (public_id, code, name, address, phone_number, email, description, status)
select gen_random_uuid(), v.code, v.name, v.address, v.phone, v.email, v.description, 'OPENING'
from (values
  ('AT-Q1', 'Trung tâm Y khoa An Tâm - Quận 1',
   '12 Nguyễn Thị Minh Khai, Quận 1, TP. Hồ Chí Minh', '028 3822 0101', 'q1@antam.example',
   'Cơ sở trung tâm, tiếp nhận khám nội tổng quát và các chuyên khoa'),
  ('AT-TD', 'Trung tâm Y khoa An Tâm - Thủ Đức',
   '45 Võ Văn Ngân, TP. Thủ Đức, TP. Hồ Chí Minh', '028 3722 0102', 'thuduc@antam.example',
   'Cơ sở khu Đông, phục vụ người dân TP. Thủ Đức và khu vực lân cận'),
  ('AT-Q7', 'Trung tâm Y khoa An Tâm - Quận 7',
   '88 Nguyễn Văn Linh, Quận 7, TP. Hồ Chí Minh', '028 3772 0103', 'q7@antam.example',
   'Cơ sở khu Nam, tiếp nhận khám tổng quát và khám theo chuyên khoa')
) as v(code, name, address, phone, email, description)
on conflict (code) do update set
  name = excluded.name,
  address = excluded.address,
  phone_number = excluded.phone_number,
  email = excluded.email,
  description = excluded.description,
  status = excluded.status;

insert into rooms (public_id, clinic_id, code, name, status)
select gen_random_uuid(), c.id, v.code, v.name, 'OPENING'
from clinics c
cross join (values
  ('P101', 'Phòng khám đa khoa 01'),
  ('P102', 'Phòng khám đa khoa 02'),
  ('P103', 'Phòng khám đa khoa 03')
) as v(code, name)
where c.code in ('AT-Q1', 'AT-TD', 'AT-Q7')
on conflict (clinic_id, code) do update set
  name = excluded.name,
  status = excluded.status;

-- Assign all demo medical staff to every demo clinic.

insert into clinic_staffs (clinic_id, staff_id)
select c.id, s.id
from clinics c
cross join staffs s
join users u on u.id = s.user_id
where c.code in ('AT-Q1', 'AT-TD', 'AT-Q7')
  and u.username like 'demo\_lt%'
on conflict do nothing;

-- Specialties and doctors --------------------------------------------------------------------

insert into specialties (code, name, description)
values
  ('NOI', 'Nội tổng quát', 'Khám và điều trị các bệnh nội khoa thường gặp'),
  ('NHI', 'Nhi khoa', 'Chăm sóc sức khỏe trẻ em từ sơ sinh đến 15 tuổi'),
  ('TIMMACH', 'Tim mạch', 'Tăng huyết áp, bệnh mạch vành, rối loạn nhịp tim'),
  ('DALIEU', 'Da liễu', 'Bệnh lý về da, tóc và móng'),
  ('TMH', 'Tai Mũi Họng', 'Bệnh lý tai, mũi, xoang và họng'),
  ('SANPHU', 'Sản phụ khoa', 'Chăm sóc sức khỏe phụ nữ và thai sản'),
  ('CXK', 'Cơ xương khớp', 'Thoái hóa khớp, viêm khớp, đau cột sống'),
  ('MAT', 'Mắt', 'Khám thị lực và các bệnh lý về mắt'),
  ('RHM', 'Răng Hàm Mặt', 'Khám răng, nướu và các bệnh lý vùng hàm mặt'),
  ('CDHA', 'Chẩn đoán hình ảnh', 'Thực hiện và đọc kết quả siêu âm, X-quang')
on conflict (code) do update set
  name = excluded.name,
  description = excluded.description,
  active = true;

insert into doctors (public_id, user_id, code, name, degree, experience, status)
select gen_random_uuid(), u.id, v.code, v.name, v.degree, v.experience, 'WORKING'
from (values
  ('demo_bs01', 'BS001', 'Nguyễn Văn An', 'Bác sĩ Chuyên khoa II', '18 năm khám nội tổng quát'),
  ('demo_bs02', 'BS002', 'Trần Thị Bích Ngọc', 'Thạc sĩ, Bác sĩ', '10 năm công tác tại khoa Nhi'),
  ('demo_bs03', 'BS003', 'Lê Hoàng Minh', 'Tiến sĩ, Bác sĩ', '15 năm điều trị tim mạch'),
  ('demo_bs04', 'BS004', 'Phạm Thu Hà', 'Bác sĩ Chuyên khoa I', '8 năm khám da liễu'),
  ('demo_bs05', 'BS005', 'Võ Quốc Khánh', 'Bác sĩ Chuyên khoa I', '12 năm khám tai mũi họng'),
  ('demo_bs06', 'BS006', 'Đặng Mỹ Linh', 'Thạc sĩ, Bác sĩ', '11 năm công tác sản phụ khoa'),
  ('demo_bs07', 'BS007', 'Bùi Đức Thắng', 'Bác sĩ Chuyên khoa II', '20 năm điều trị cơ xương khớp'),
  ('demo_bs08', 'BS008', 'Hồ Ngọc Anh', 'Bác sĩ', '6 năm khám mắt'),
  ('demo_bs09', 'BS009', 'Ngô Thanh Tùng', 'Bác sĩ Chuyên khoa I', '9 năm khám nội và tim mạch'),
  ('demo_bs10', 'BS010', 'Dương Khánh Vy', 'Bác sĩ', '5 năm khám nội và nhi')
) as v(username, code, name, degree, experience)
join users u on u.username = v.username
on conflict do nothing;

-- Public doctor profile: introduction and photo. The photos are AI-generated portraits of these
-- fictional doctors, hosted at fixed paths so that a re-run restores them.

create temporary table demo_doctor_profiles (
  code text, bio text, photo_url text
) on commit drop;

insert into demo_doctor_profiles values
  ('BS001',
   'Theo dõi và điều trị các bệnh nội khoa mạn tính như tăng huyết áp, đái tháo đường, rối loạn mỡ máu. Chú trọng giải thích rõ kết quả để người bệnh chủ động chăm sóc sức khỏe.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472174/demo/doctors/BS001.png'),
  ('BS002',
   'Khám và tư vấn dinh dưỡng, tiêm chủng, các bệnh hô hấp và tiêu hóa thường gặp ở trẻ. Nhẹ nhàng với trẻ và dành thời gian hướng dẫn phụ huynh chăm con tại nhà.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472176/demo/doctors/BS002.jpg'),
  ('BS003',
   'Chuyên đánh giá nguy cơ tim mạch, điều trị tăng huyết áp, bệnh mạch vành và rối loạn nhịp tim. Hướng dẫn người bệnh phòng ngừa biến cố lâu dài.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472178/demo/doctors/BS003.jpg'),
  ('BS004',
   'Điều trị mụn, viêm da cơ địa, nấm da và các bệnh về tóc, móng. Tư vấn chăm sóc da phù hợp với từng người, hạn chế dùng thuốc không cần thiết.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472180/demo/doctors/BS004.jpg'),
  ('BS005',
   'Khám và điều trị viêm mũi xoang, viêm họng, viêm tai giữa, rối loạn giọng nói. Thực hiện nội soi tai mũi họng khi cần chẩn đoán.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472183/demo/doctors/BS005.jpg'),
  ('BS006',
   'Khám phụ khoa định kỳ, theo dõi thai kỳ và tư vấn sức khỏe sinh sản. Lắng nghe, tôn trọng sự riêng tư của người bệnh.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472185/demo/doctors/BS006.jpg'),
  ('BS007',
   'Điều trị thoái hóa khớp, viêm khớp, đau cột sống và loãng xương. Kết hợp thuốc với hướng dẫn vận động để người bệnh sinh hoạt thoải mái hơn.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472188/demo/doctors/BS007.jpg'),
  ('BS008',
   'Đo thị lực, khám tật khúc xạ, khô mắt và các bệnh mắt thường gặp. Tư vấn bảo vệ mắt cho người làm việc nhiều với màn hình.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472190/demo/doctors/BS008.jpg'),
  ('BS009',
   'Khám nội tổng quát và tim mạch, theo dõi người bệnh có nhiều bệnh nền. Ưu tiên phát hiện sớm và giải thích hướng điều trị dễ hiểu.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472192/demo/doctors/BS009.jpg'),
  ('BS010',
   'Khám bệnh nội khoa và nhi thường gặp, tư vấn phòng bệnh cho cả gia đình. Tận tâm, kiên nhẫn với người bệnh ở mọi độ tuổi.',
   'https://res.cloudinary.com/def7hpqvd/image/upload/v1798472194/demo/doctors/BS010.jpg');

update doctors d
set bio = p.bio,
    updated_at = now()
from demo_doctor_profiles p, users u
where d.code = p.code and u.id = d.user_id and u.username like 'demo\_bs%';

update users u
set avatar_url = p.photo_url,
    updated_at = now()
from demo_doctor_profiles p
join doctors d on d.code = p.code
where u.id = d.user_id and u.username like 'demo\_bs%';

insert into doctor_specialities (doctor_id, specialty_id)
select d.id, s.id
from (values
  ('BS001', 'NOI'), ('BS002', 'NHI'), ('BS003', 'TIMMACH'), ('BS003', 'NOI'),
  ('BS004', 'DALIEU'), ('BS005', 'TMH'), ('BS006', 'SANPHU'), ('BS007', 'CXK'),
  ('BS008', 'MAT'), ('BS009', 'NOI'), ('BS009', 'TIMMACH'), ('BS010', 'NOI'), ('BS010', 'NHI')
) as v(doctor_code, specialty_code)
join doctors d on d.code = v.doctor_code
join specialties s on s.code = v.specialty_code
on conflict do nothing;

-- Medical items, packages and standalone services --------------------------------------------

create temporary table demo_medical_items (
  name text, type text, price numeric, description text, instruction text
) on commit drop;

insert into demo_medical_items values
  ('Khám nội tổng quát', 'CLINICAL', 150000, 'Khám lâm sàng, đo sinh hiệu', null),
  ('Khám nhi', 'CLINICAL', 150000, 'Khám lâm sàng và đánh giá tăng trưởng',
   'Mang theo sổ tiêm chủng'),
  ('Khám phụ khoa', 'CLINICAL', 200000, 'Khám phụ khoa định kỳ',
   'Không đến khám trong kỳ kinh nguyệt'),
  ('Khám mắt', 'CLINICAL', 120000, 'Khám thị lực và các bệnh lý thường gặp ở mắt', null),
  ('Khám tai mũi họng', 'CLINICAL', 150000, 'Khám tai, mũi, xoang và họng', null),
  ('Khám răng hàm mặt', 'CLINICAL', 150000, 'Khám răng, nướu và vùng hàm mặt', null),
  ('Khám da liễu', 'CLINICAL', 150000, 'Khám các bệnh lý da, tóc và móng', null),
  ('Khám tim mạch', 'CLINICAL', 200000, 'Khám và đánh giá nguy cơ tim mạch', null),
  ('Khám cơ xương khớp', 'CLINICAL', 180000, 'Khám đau và bệnh lý cơ xương khớp', null),
  ('Tổng phân tích tế bào máu', 'LAB', 90000, 'Công thức máu', null),
  ('Đường huyết lúc đói', 'LAB', 40000, 'Định lượng glucose máu',
   'Nhịn ăn ít nhất 8 giờ'),
  ('HbA1c', 'LAB', 90000, 'Đánh giá đường huyết trung bình trong khoảng 2-3 tháng', null),
  ('Creatinine máu', 'LAB', 50000, 'Đánh giá chức năng thận', null),
  ('Men gan AST, ALT', 'LAB', 80000, 'Định lượng enzyme gan AST và ALT', null),
  ('Bộ mỡ máu', 'LAB', 160000, 'Cholesterol, HDL, LDL, Triglyceride', 'Nhịn ăn ít nhất 8 giờ'),
  ('Urea máu', 'LAB', 50000, 'Định lượng urea hỗ trợ đánh giá chức năng thận', null),
  ('HBsAg', 'LAB', 120000, 'Sàng lọc kháng nguyên bề mặt vi-rút viêm gan B', null),
  ('Anti-HBs', 'LAB', 120000, 'Định lượng kháng thể kháng vi-rút viêm gan B', null),
  ('Anti-HCV', 'LAB', 150000, 'Sàng lọc kháng thể vi-rút viêm gan C', null),
  ('Acid uric máu', 'LAB', 50000, 'Định lượng acid uric trong máu', null),
  ('AFP', 'LAB', 180000, 'Xét nghiệm dấu ấn AFP hỗ trợ đánh giá bệnh lý gan', null),
  ('CEA', 'LAB', 180000, 'Xét nghiệm dấu ấn CEA hỗ trợ đánh giá bệnh lý tiêu hóa', null),
  ('CA-125', 'LAB', 220000, 'Xét nghiệm dấu ấn CA-125 theo chỉ định lâm sàng', null),
  ('PSA', 'LAB', 180000, 'Xét nghiệm PSA theo chỉ định lâm sàng', null),
  ('Pap smear', 'LAB', 250000, 'Xét nghiệm tế bào học cổ tử cung', null),
  ('HPV DNA', 'LAB', 850000, 'Xét nghiệm HPV nguy cơ cao theo chỉ định lâm sàng', null),
  ('Máu ẩn trong phân FOB', 'LAB', 120000, 'Xét nghiệm máu ẩn trong phân', null),
  ('Calci máu', 'LAB', 50000, 'Định lượng calci toàn phần trong máu', null),
  ('Vitamin D', 'LAB', 250000, 'Định lượng 25-OH Vitamin D', null),
  ('Albumin máu', 'LAB', 50000, 'Định lượng albumin huyết thanh', null),
  ('Tổng phân tích nước tiểu', 'LAB', 50000, 'Xét nghiệm nước tiểu', null),
  ('Đo mật độ xương DXA', 'IMAGING', 450000, 'Đo mật độ xương tại cột sống thắt lưng và cổ xương đùi', null),
  ('X-quang hai khớp gối', 'IMAGING', 250000, 'Chụp X-quang khớp gối hai bên', null),
  ('Siêu âm bụng tổng quát', 'IMAGING', 180000, 'Siêu âm các cơ quan trong ổ bụng',
   'Uống nhiều nước và nhịn tiểu trước khi siêu âm'),
  ('Siêu âm tuyến giáp', 'IMAGING', 180000, 'Khảo sát hình thái tuyến giáp', null),
  ('Siêu âm vú', 'IMAGING', 250000, 'Khảo sát mô tuyến vú theo chỉ định lâm sàng', null),
  ('Nội soi tai mũi họng NBI', 'IMAGING', 350000, 'Nội soi tai mũi họng với công nghệ NBI', null),
  ('CT phổi liều thấp', 'IMAGING', 1200000, 'Chụp CT phổi liều thấp theo chỉ định lâm sàng',
   'Thông báo trước nếu đang mang thai hoặc nghi ngờ mang thai'),
  ('MRI não', 'IMAGING', 2200000, 'Chụp cộng hưởng từ não theo chỉ định lâm sàng',
   'Thông báo trước nếu có thiết bị hoặc dị vật kim loại trong cơ thể'),
  ('Đo InBody', 'OTHER', 100000, 'Phân tích thành phần cơ thể', null),
  ('X-quang ngực thẳng', 'IMAGING', 120000, 'Chụp X-quang tim phổi',
   'Báo trước nếu đang hoặc nghi ngờ mang thai'),
  ('Điện tâm đồ', 'OTHER', 80000, 'Ghi điện tim 12 chuyển đạo', null),
  ('Siêu âm tim', 'IMAGING', 300000, 'Siêu âm Doppler tim', null),
  ('Tiêm vắc xin cúm', 'VACCINATION', 350000, 'Một liều vắc xin cúm mùa',
   'Báo bác sĩ nếu đang sốt hoặc có tiền sử dị ứng');

-- Update known demo items in place, preserving IDs referenced by packages and services.
update medical_items i
set type = d.type,
    price = d.price,
    description = d.description,
    instruction = d.instruction
from demo_medical_items d
where i.name = d.name;

insert into medical_items (public_id, name, type, price, description, instruction)
select gen_random_uuid(), d.name, d.type, d.price, d.description, d.instruction
from demo_medical_items d
where not exists (select 1 from medical_items i where i.name = d.name);

create temporary table demo_packages (
  code text, name text, class text, target text, min_age int, max_age int,
  minutes int, price numeric, description text, instruction text, specialties text[], items text[]
) on commit drop;

insert into demo_packages values
  ('GOI-TQ-CB', 'Khám sức khỏe tổng quát cơ bản', 'STANDARD', 'BOTH', 18, null, 20, 550000,
   'Đánh giá sức khỏe định kỳ gồm khám lâm sàng và các xét nghiệm cơ bản cho người trưởng thành.',
   'Nhịn ăn ít nhất 8 giờ trước khi lấy máu.',
   array['NOI'],
   array['Khám nội tổng quát', 'Tổng phân tích tế bào máu', 'Đường huyết lúc đói',
         'Tổng phân tích nước tiểu']),
  ('GOI-TQ-NC', 'Khám sức khỏe tổng quát nâng cao', 'ADVANCED', 'BOTH', 18, null, 20, 1450000,
   'Đánh giá sức khỏe tổng quát, chức năng gan thận, mỡ máu và chẩn đoán hình ảnh cơ bản.',
   'Nhịn ăn ít nhất 8 giờ trước khi lấy máu. Uống nước và nhịn tiểu trước siêu âm bụng.',
   array['NOI'],
   array['Khám nội tổng quát', 'Tổng phân tích tế bào máu', 'Đường huyết lúc đói', 'HbA1c',
         'Creatinine máu', 'Men gan AST, ALT', 'Bộ mỡ máu', 'Tổng phân tích nước tiểu',
         'Siêu âm bụng tổng quát', 'X-quang ngực thẳng', 'Điện tâm đồ']),
  ('GOI-TQ-NAM-TC', 'Khám tổng quát nam tiêu chuẩn', 'STANDARD', 'MALE', 18, null, 20, 1840000,
   'Khám sức khỏe nam giới gồm khám lâm sàng, xét nghiệm chuyển hóa và tầm soát theo chỉ định.',
   'Nhịn ăn ít nhất 8 giờ trước khi lấy máu.',
   array['NOI'],
   array['Khám nội tổng quát', 'Tổng phân tích tế bào máu', 'Đường huyết lúc đói', 'HbA1c',
         'Creatinine máu', 'Men gan AST, ALT', 'Bộ mỡ máu', 'PSA',
         'Tổng phân tích nước tiểu', 'Điện tâm đồ', 'X-quang ngực thẳng']),
  ('GOI-TQ-NU-TC', 'Khám tổng quát nữ tiêu chuẩn', 'STANDARD', 'FEMALE', 18, null, 20, 1840000,
   'Khám sức khỏe nữ giới gồm khám lâm sàng, phụ khoa, xét nghiệm cơ bản và siêu âm vú.',
   'Nhịn ăn ít nhất 8 giờ trước khi lấy máu. Không khám phụ khoa trong kỳ kinh nguyệt.',
   array['NOI', 'SANPHU'],
   array['Khám nội tổng quát', 'Khám phụ khoa', 'Tổng phân tích tế bào máu',
         'Đường huyết lúc đói', 'HbA1c', 'Creatinine máu', 'Men gan AST, ALT', 'Bộ mỡ máu',
         'Pap smear', 'Siêu âm vú', 'Tổng phân tích nước tiểu']),
  ('GOI-TIM', 'Tầm soát tim mạch cơ bản', 'SPECIALIZED', 'BOTH', 30, null, 20, 1150000,
   'Đánh giá nguy cơ tim mạch qua khám chuyên khoa, xét nghiệm mỡ máu, điện tâm đồ và siêu âm tim.',
   'Nhịn ăn ít nhất 8 giờ trước khi lấy máu. Mang theo kết quả khám tim mạch cũ nếu có.',
   array['TIMMACH'],
   array['Khám tim mạch', 'Bộ mỡ máu', 'Đường huyết lúc đói', 'Điện tâm đồ', 'Siêu âm tim']),
  ('GOI-PK', 'Khám sức khỏe phụ nữ cơ bản', 'SPECIALIZED', 'FEMALE', 18, null, 20, 650000,
   'Khám phụ khoa định kỳ kết hợp xét nghiệm máu cơ bản và siêu âm bụng.',
   'Không đến khám trong kỳ kinh nguyệt. Uống nước và nhịn tiểu trước siêu âm.',
   array['SANPHU'],
   array['Khám phụ khoa', 'Tổng phân tích tế bào máu', 'Tổng phân tích nước tiểu',
         'Siêu âm bụng tổng quát']),
  ('GOI-NHI', 'Khám sức khỏe định kỳ cho trẻ', 'STANDARD', 'BOTH', 0, 15, 20, 390000,
   'Khám nhi và đánh giá sức khỏe định kỳ cho trẻ em đến 15 tuổi.',
   'Mang theo sổ tiêm chủng và hồ sơ khám bệnh trước đây nếu có.',
   array['NHI'], array['Khám nhi', 'Tổng phân tích tế bào máu']),
  ('GOI-TIENHONNHAN', 'Khám sức khỏe tiền hôn nhân', 'SPECIALIZED', 'BOTH', 18, null, 20, 890000,
   'Đánh giá sức khỏe tổng quát và sàng lọc một số bệnh truyền nhiễm trước hôn nhân.',
   'Nhịn ăn ít nhất 8 giờ trước khi lấy máu.',
   array['NOI'],
   array['Khám nội tổng quát', 'Tổng phân tích tế bào máu', 'Đường huyết lúc đói',
         'Creatinine máu', 'HBsAg', 'Anti-HCV', 'Tổng phân tích nước tiểu']),
  ('GOI-CXK-50', 'Tầm soát cơ xương khớp từ 50 tuổi', 'SPECIALIZED', 'BOTH', 50, null, 20, 1250000,
   'Đánh giá sức khỏe xương khớp, mật độ xương và nguy cơ loãng xương.',
   'Thông báo trước nếu đang mang thai hoặc nghi ngờ mang thai.',
   array['CXK'],
   array['Khám cơ xương khớp', 'Đo mật độ xương DXA', 'X-quang hai khớp gối',
         'Calci máu', 'Vitamin D', 'Albumin máu']),
  -- Cheap on purpose: with DEPOSIT_PERCENT=100 it asks for 5,000 VND, to try a real SePay transfer.
  ('GOI-SEPAY', 'Gói khám thử thanh toán', 'STANDARD', 'BOTH', 0, null, 20, 5000,
   'Gói giá nhỏ dùng để thử thanh toán chuyển khoản.', null,
   array['NOI'], array['Khám nội tổng quát']);

insert into medical_packages (public_id, code, name)
select gen_random_uuid(), p.code, p.name from demo_packages p
on conflict (code) do update set name = excluded.name;

-- Keep the seeded package version aligned with its canonical demo definition.
update package_versions v
set code = p.code,
    name = p.name,
    class = p.class,
    target = p.target,
    min_age = p.min_age,
    max_age = p.max_age,
    consultation_minutes = p.minutes,
    unit_price = p.price,
    description = p.description,
    instruction = p.instruction,
    status = 'OPENING',
    effective_from = least(v.effective_from, now()),
    effective_to = null
from demo_packages p
join medical_packages m on m.code = p.code
where v.package_id = m.id and v.version = 'v1.0';

insert into package_versions (package_id, version, code, name, class, target, min_age, max_age,
                              consultation_minutes, unit_price, description, instruction, status,
                              effective_from)
select m.id, 'v1.0', p.code, p.name, p.class, p.target, p.min_age, p.max_age, p.minutes, p.price,
       p.description, p.instruction, 'OPENING', now()
from demo_packages p
join medical_packages m on m.code = p.code
-- Do not create a seeded version if this package already has a separately managed version.
where not exists (select 1 from package_versions v where v.package_id = m.id);

insert into package_version_items (package_version_id, item_id, "position", quantity,
                                   item_name_snapshot, instruction_snapshot)
select v.id, i.id, x.position, 1, i.name, i.instruction
from demo_packages p
join medical_packages m on m.code = p.code
join package_versions v on v.package_id = m.id and v.version = 'v1.0'
cross join lateral unnest(p.items) with ordinality as x(item_name, position)
join medical_items i on i.name = x.item_name
on conflict (item_id, package_version_id) do update set
  position = excluded.position,
  quantity = excluded.quantity,
  item_name_snapshot = excluded.item_name_snapshot,
  instruction_snapshot = excluded.instruction_snapshot;

insert into package_specialities (package_id, specialty_id)
select m.id, s.id
from demo_packages p
join medical_packages m on m.code = p.code
cross join lateral unnest(p.specialties) as x(specialty_code)
join specialties s on s.code = x.specialty_code
on conflict do nothing;

create temporary table demo_services (
  name text, minutes int, price numeric, target text, min_age int, max_age int,
  description text, instruction text, item text
) on commit drop;

insert into demo_services values
  ('Khám nội theo yêu cầu', 20, 180000, 'BOTH', 0, null,
   'Khám và tư vấn các vấn đề nội khoa thường gặp.', null,
   'Khám nội tổng quát'),
  ('Khám tim mạch', 20, 250000, 'BOTH', 18, null,
   'Khám chuyên khoa và đánh giá nguy cơ tim mạch.', null, 'Khám tim mạch'),
  ('Đo điện tim', 20, 100000, 'BOTH', 0, null,
   'Ghi và trả kết quả điện tâm đồ 12 chuyển đạo.', null, 'Điện tâm đồ'),
  ('Siêu âm bụng', 30, 200000, 'BOTH', 0, null, 'Siêu âm các cơ quan trong ổ bụng.',
   'Uống nhiều nước và nhịn tiểu trước khi siêu âm', 'Siêu âm bụng tổng quát'),
  ('Tiêm phòng cúm', 20, 380000, 'BOTH', 6, null,
   'Khám sàng lọc và tiêm một liều vắc xin cúm mùa.',
   'Báo nhân viên y tế nếu đang sốt hoặc có tiền sử dị ứng',
   'Tiêm vắc xin cúm'),
  ('Khám mắt', 20, 150000, 'BOTH', 0, null,
   'Khám thị lực và tư vấn các vấn đề về mắt.', null, 'Khám mắt'),
  ('Khám tai mũi họng', 20, 180000, 'BOTH', 0, null,
   'Khám tai, mũi, xoang và họng.', null, 'Khám tai mũi họng'),
  ('Khám da liễu', 20, 180000, 'BOTH', 0, null,
   'Khám và tư vấn các bệnh lý da, tóc và móng.', null, 'Khám da liễu');

update medical_services m
set duration_minutes = s.minutes,
    price = s.price,
    target = s.target,
    min_age = s.min_age,
    max_age = s.max_age,
    description = s.description,
    instruction = s.instruction
from demo_services s
where m.name = s.name;

insert into medical_services (public_id, name, duration_minutes, price, target, min_age, max_age,
                              description, instruction)
select gen_random_uuid(), s.name, s.minutes, s.price, s.target, s.min_age, s.max_age,
       s.description, s.instruction
from demo_services s
where not exists (select 1 from medical_services m where m.name = s.name);

insert into medical_service_items (service_id, item_id)
select m.id, i.id
from demo_services s
join medical_services m on m.name = s.name
join medical_items i on i.name = s.item
on conflict do nothing;

-- Patient profiles ---------------------------------------------------------------------------
-- Cards are valid for one year, except BN06 which expires soon (to exercise the reminder flow).

insert into patients (public_id, user_id, full_name, date_of_birth, gender, phone, contact_email,
                      address, identity_type, identity_number, identity_issuer, class,
                      card_number, card_activated_at, card_expires_at)
select gen_random_uuid(), u.id, v.full_name, v.date_of_birth::date, v.gender, v.phone, u.email,
       v.address, 'CCCD', v.identity_number, 'Cục Cảnh sát QLHC về TTXH', v.class,
       v.card_number, now(), now() + v.card_valid_for::interval
from (values
  ('demo_bn01', 'Nguyễn Minh Quân', '1998-03-12', 'MALE', '0900 000 001',
   '5 Lê Lợi, Quận 1, TP. Hồ Chí Minh', '000000000001', 'PERSONAL', 'BN2026-DEMO0001', '1 year'),
  ('demo_bn02', 'Trần Thảo Nhi', '2001-07-25', 'FEMALE', '0900 000 002',
   '20 Kha Vạn Cân, TP. Thủ Đức, TP. Hồ Chí Minh', '000000000002', 'PERSONAL',
   'BN2026-DEMO0002', '1 year'),
  ('demo_bn03', 'Lê Văn Phúc', '1975-11-02', 'MALE', '0900 000 003',
   '101 Huỳnh Tấn Phát, Quận 7, TP. Hồ Chí Minh', '000000000003', 'VIP',
   'BN2026-DEMO0003', '1 year'),
  ('demo_bn04', 'Phạm Thị Hồng', '1966-01-18', 'FEMALE', '0900 000 004',
   '33 Điện Biên Phủ, Bình Thạnh, TP. Hồ Chí Minh', '000000000004', 'PERSONAL',
   'BN2026-DEMO0004', '1 year'),
  ('demo_bn05', 'Hoàng Gia Bảo', '2017-09-05', 'MALE', '0900 000 005',
   '7 Phạm Văn Đồng, TP. Thủ Đức, TP. Hồ Chí Minh', '000000000005', 'PERSONAL',
   'BN2026-DEMO0005', '1 year'),
  ('demo_bn06', 'Đỗ Khánh Linh', '1990-05-30', 'FEMALE', '0900 000 006',
   '64 Cách Mạng Tháng Tám, Quận 3, TP. Hồ Chí Minh', '000000000006', 'PERSONAL',
   'BN2026-DEMO0006', '20 days')
) as v(username, full_name, date_of_birth, gender, phone, address, identity_number, class,
       card_number, card_valid_for)
join users u on u.username = v.username
on conflict do nothing;

-- Doctor schedules ---------------------------------------------------------------------------
-- Monday to Saturday, morning and afternoon, in all 9 demo rooms. Each day 9 of the 10 doctors
-- work a full day in one room. The assignment depends only on the date, so reruns agree.

with demo_rooms as (
  select r.id as room_id, row_number() over (order by c.code, r.code) - 1 as room_no
  from rooms r
  join clinics c on c.id = r.clinic_id
  where c.code in ('AT-Q1', 'AT-TD', 'AT-Q7') and r.code in ('P101', 'P102', 'P103')
    and c.status = 'OPENING' and r.status = 'OPENING'
),
demo_doctors as (
  select d.id as doctor_id, d.status,
         substring(d.code from 3)::int - 1 as doctor_no,
         array(select ds.specialty_id from doctor_specialities ds
               where ds.doctor_id = d.id order by ds.specialty_id) as specialty_ids
  from doctors d
  join users u on u.id = d.user_id
  where u.username like 'demo\_bs%' and d.code ~ '^BS[0-9]{3}$'
),
days as (
  select day::date as work_date, day::date - date '2026-01-01' as day_no
  from generate_series(
         (now() at time zone 'Asia/Ho_Chi_Minh')::date,
         (now() at time zone 'Asia/Ho_Chi_Minh')::date + 30,
         interval '1 day') as day
  where extract(isodow from day) < 7
)
insert into doctor_schedules (public_id, doctor_id, specialty_id, room_id, shift_id, work_date,
                              start_at, end_at, general_capacity, specialist_capacity, status)
select gen_random_uuid(), d.doctor_id,
       -- Doctors with two specialties switch between morning and afternoon, with half of them
       -- starting on the other one, so every specialty is available on every working day.
       d.specialty_ids[1 + (d.doctor_no / 6 + case s.code when 'MORNING' then 0 else 1 end)
                           % cardinality(d.specialty_ids)],
       r.room_id, s.id, days.work_date,
       (days.work_date + s.start_time) at time zone 'Asia/Ho_Chi_Minh',
       (days.work_date + s.end_time) at time zone 'Asia/Ho_Chi_Minh',
       8, 4, 'OPEN'
from days
cross join demo_rooms r
join demo_doctors d on d.doctor_no = (r.room_no + days.day_no) % 10
join shifts s on s.code in ('MORNING', 'AFTERNOON')
where d.status = 'WORKING'
  and cardinality(d.specialty_ids) > 0
  and not exists (select 1 from doctor_schedules x
                  where x.doctor_id = d.doctor_id and x.work_date = days.work_date
                    and x.shift_id = s.id)
-- Skips shifts that overlap a schedule someone created by hand.
on conflict do nothing;

-- Ten-minute slots, matching what the schedule API generates.
insert into doctor_schedule_slots (schedule_id, start_at, end_at)
select s.id, slot_start, slot_start + interval '10 minutes'
from doctor_schedules s
join doctors d on d.id = s.doctor_id
join users u on u.id = d.user_id
cross join lateral generate_series(
  s.start_at, s.end_at - interval '10 minutes', interval '10 minutes') as slot_start
where u.username like 'demo\_bs%'
  and not exists (select 1 from doctor_schedule_slots x where x.schedule_id = s.id)
on conflict do nothing;

-- One confirmed appointment for demo_bn01, created once: later runs leave the appointment, its
-- slots and its history as they are.

with picked_slot as (
  select sl.schedule_id, sl.start_at
  from doctor_schedule_slots sl
  join doctor_schedules ds on ds.id = sl.schedule_id
  join doctors d on d.id = ds.doctor_id
  join users du on du.id = d.user_id
  -- A 20 minute visit takes this slot and the one right after it; both must be free.
  join doctor_schedule_slots nx on nx.schedule_id = sl.schedule_id and nx.start_at = sl.end_at
  where du.username like 'demo\_bs%'
    and ds.status = 'OPEN'
    and sl.status = 'AVAILABLE'
    and nx.status = 'AVAILABLE'
    and sl.start_at > now()
    and not exists (
      select 1 from appointment_slots x
      where x.slot_id in (sl.id, nx.id) and x.released_at is null
    )
    and not exists (select 1 from appointments where code = 'DEMO-BN01-001')
  order by sl.start_at, sl.schedule_id
  limit 1
),
demo_patient as (
  select p.id
  from patients p
  join users u on u.id = p.user_id
  where u.username = 'demo_bn01'
),
inserted as (
  insert into appointments (
    public_id, code, patient_id, schedule_id, start_at, end_at, status, source,
    price_snapshot, deposit_required, cancellation_policy_snapshot,
    created_at, updated_at
  )
  select gen_random_uuid(), 'DEMO-BN01-001',
         dp.id, ps.schedule_id, ps.start_at, ps.start_at + interval '20 minutes',
         'CONFIRMED', 'ONLINE', 300000, 0,
         '{"freeCancellationHours":24,"eligibleDepositRefundPercent":100}',
         now(), now()
  from demo_patient dp cross join picked_slot ps
  on conflict (code) do nothing
  returning id, patient_id, schedule_id, start_at, end_at
),
reserved as (
  insert into appointment_slots (appointment_id, slot_id, reserved_at, released_at)
  select i.id, sl.id, now(), null
  from inserted i
  join doctor_schedule_slots sl
    on sl.schedule_id = i.schedule_id and sl.start_at >= i.start_at and sl.start_at < i.end_at
)
insert into appointment_histories (
  appointment_id, action, actor, actor_patient_id,
  new_status, new_schedule_id, new_start_at, new_end_at, created_at
)
select i.id, 'CREATED', 'PATIENT', i.patient_id,
       'CONFIRMED', i.schedule_id, i.start_at, i.end_at, now()
from inserted i;

commit;

-- Summary of the demo rows.
select 'accounts' as item, count(*) from users where username like 'demo\_%'
union all select 'clinics', count(*) from clinics where code in ('AT-Q1', 'AT-TD', 'AT-Q7')
union all select 'rooms', count(*) from rooms r join clinics c on c.id = r.clinic_id
  where c.code in ('AT-Q1', 'AT-TD', 'AT-Q7')
union all select 'doctors', count(*) from doctors d join users u on u.id = d.user_id
  where u.username like 'demo\_bs%'
union all select 'medical_staff', count(*) from staffs s join users u on u.id = s.user_id
  where u.username like 'demo\_lt%'
union all select 'patients', count(*) from patients p join users u on u.id = p.user_id
  where u.username like 'demo\_bn%'
union all select 'packages', count(*) from medical_packages
  where code in ('GOI-TQ-CB', 'GOI-TQ-NC', 'GOI-TQ-NAM-TC', 'GOI-TQ-NU-TC',
                 'GOI-TIM', 'GOI-PK', 'GOI-NHI', 'GOI-TIENHONNHAN', 'GOI-CXK-50', 'GOI-SEPAY')
union all select 'schedules', count(*) from doctor_schedules s join doctors d on d.id = s.doctor_id
  join users u on u.id = d.user_id where u.username like 'demo\_bs%'
union all select 'slots', count(*) from doctor_schedule_slots x
  join doctor_schedules s on s.id = x.schedule_id join doctors d on d.id = s.doctor_id
  join users u on u.id = d.user_id where u.username like 'demo\_bs%';
