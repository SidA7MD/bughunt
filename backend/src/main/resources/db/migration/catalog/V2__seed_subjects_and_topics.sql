-- Seed catalogue: three subjects and their first topics, named in Arabic, French and English.
-- Seed misconceptions come with phase 3 (README, open points). Names to be reviewed by native speakers before the demo.
INSERT INTO subjects (id, names, icon) VALUES
    ('0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601', '{"ar": "البرمجة", "fr": "Programmation", "en": "Programming"}', 'code'),
    ('0194b1c2-1b22-7d4f-9a02-b2c3d4e5f602', '{"ar": "الإحصاء", "fr": "Statistiques", "en": "Statistics"}', 'chart'),
    ('0194b1c2-1b23-7d4f-9a02-b2c3d4e5f603', '{"ar": "الفيزياء", "fr": "Physique", "en": "Physics"}', 'atom');

INSERT INTO topics (id, subject_id, names) VALUES
    ('0194b1c2-2c31-7e50-8b03-c3d4e5f60701', '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
        '{"ar": "المتغيرات والمراجع", "fr": "Variables et références", "en": "Variables and references"}'),
    ('0194b1c2-2c32-7e50-8b03-c3d4e5f60702', '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
        '{"ar": "الحلقات التكرارية", "fr": "Boucles", "en": "Loops"}'),
    ('0194b1c2-2c33-7e50-8b03-c3d4e5f60703', '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
        '{"ar": "الدوال ونطاق المتغيرات", "fr": "Fonctions et portée", "en": "Functions and scope"}'),
    ('0194b1c2-2c34-7e50-8b03-c3d4e5f60704', '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
        '{"ar": "الاستدعاء الذاتي", "fr": "Récursivité", "en": "Recursion"}'),
    ('0194b1c2-2c35-7e50-8b03-c3d4e5f60705', '0194b1c2-1b22-7d4f-9a02-b2c3d4e5f602',
        '{"ar": "الاحتمالات", "fr": "Probabilités", "en": "Probability"}'),
    ('0194b1c2-2c36-7e50-8b03-c3d4e5f60706', '0194b1c2-1b22-7d4f-9a02-b2c3d4e5f602',
        '{"ar": "المتوسطات والتشتت", "fr": "Moyennes et dispersion", "en": "Averages and spread"}'),
    ('0194b1c2-2c37-7e50-8b03-c3d4e5f60707', '0194b1c2-1b22-7d4f-9a02-b2c3d4e5f602',
        '{"ar": "الارتباط والسببية", "fr": "Corrélation et causalité", "en": "Correlation and causation"}'),
    ('0194b1c2-2c38-7e50-8b03-c3d4e5f60708', '0194b1c2-1b22-7d4f-9a02-b2c3d4e5f602',
        '{"ar": "أخذ العينات", "fr": "Échantillonnage", "en": "Sampling"}'),
    ('0194b1c2-2c39-7e50-8b03-c3d4e5f60709', '0194b1c2-1b23-7d4f-9a02-b2c3d4e5f603',
        '{"ar": "القوى والحركة", "fr": "Forces et mouvement", "en": "Forces and motion"}'),
    ('0194b1c2-2c3a-7e50-8b03-c3d4e5f6070a', '0194b1c2-1b23-7d4f-9a02-b2c3d4e5f603',
        '{"ar": "الطاقة", "fr": "Énergie", "en": "Energy"}'),
    ('0194b1c2-2c3b-7e50-8b03-c3d4e5f6070b', '0194b1c2-1b23-7d4f-9a02-b2c3d4e5f603',
        '{"ar": "الدوائر الكهربائية", "fr": "Circuits électriques", "en": "Electric circuits"}');
