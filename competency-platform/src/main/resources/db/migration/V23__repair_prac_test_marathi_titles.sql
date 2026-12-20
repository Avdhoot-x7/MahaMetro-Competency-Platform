-- V23: Repair corrupted '?' UTF-8 Marathi titles on seeded practice mock tests
UPDATE test
SET title_mr = 'ट्रेन ऑपरेशन्स आणि कॅब सुरक्षा सराव चाचणी'
WHERE code = 'PRAC-TO-01' AND (title_mr LIKE '%??%' OR title_mr = '');

UPDATE test
SET title_mr = 'स्टेशन इंटरलॉकिंग आणि सिग्नलिंग सराव चाचणी'
WHERE code = 'PRAC-SC-01' AND (title_mr LIKE '%??%' OR title_mr = '');

UPDATE test
SET title_mr = 'महा मेट्रो सामान्य सुरक्षा व आपत्कालीन कार्यपद्धती सराव चाचणी'
WHERE code = 'PRAC-GEN-01' AND (title_mr LIKE '%??%' OR title_mr = '');
