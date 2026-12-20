-- V18: Seed Complete 4-Option Sets for Questions Missing Options (101, 105, 107, 125, 126, 154, 158, 161, 164, 176, 182, 183, 188, 192, 193, 198, 204, 208, 210, 213, 214, 229, 237, 238, 240)
-- All Marathi pedagogical text conforms strictly to Maha Metro standards: formal tone, 'टप्पा' terminology, no markdown asterisks.

-- Q101: C01-0002 Passenger collapsed sequence
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(101, 1, 'पहिला टप्पा: प्रतिसाद व श्वासोच्छ्वास तपासा -> दुसरा टप्पा: स्टेशन नियंत्रक / वैद्यकीय आणीबाणीला कॉल करा -> तिसरा टप्पा: CPR सुरू करा -> चौथा टप्पा: गर्दी दूर करा', 'पहिला टप्पा: प्रतिसाद व श्वासोच्छ्वास तपासा -> दुसरा टप्पा: स्टेशन नियंत्रक / वैद्यकीय आणीबाणीला कॉल करा -> तिसरा टप्पा: CPR सुरू करा -> चौथा टप्पा: गर्दी दूर करा', 1, '', ''),
(101, 2, 'पहिला टप्पा: रुग्णवाहिकेची वाट पहा -> दुसरा टप्पा: पाणी द्या -> तिसरा टप्पा: नातेवाईकांना कळवा -> चौथा टप्पा: अहवाल लिहा', 'पहिला टप्पा: रुग्णवाहिकेची वाट पहा -> दुसरा टप्पा: पाणी द्या -> तिसरा टप्पा: नातेवाईकांना कळवा -> चौथा टप्पा: अहवाल लिहा', 0, '', ''),
(101, 3, 'पहिला टप्पा: प्रवाशाला बाकावर हलवा -> दुसरा टप्पा: 10 मिनिटे विश्रांती द्या -> तिसरा टप्पा: तिकिट तपासा -> चौथा टप्पा: सुरक्षा रक्षकाला बोलवा', 'पहिला टप्पा: प्रवाशाला बाकावर हलवा -> दुसरा टप्पा: 10 मिनिटे विश्रांती द्या -> तिसरा टप्पा: तिकिट तपासा -> चौथा टप्पा: सुरक्षा रक्षकाला बोलवा', 0, '', ''),
(101, 4, 'पहिला टप्पा: ध्वनिक्षेपकावरून घोषणा करा -> दुसरा टप्पा: स्थानक रिकामे करा -> तिसरा टप्पा: CoE शी संपर्क साधा -> चौथा टप्पा: पोलिस बोलवा', 'पहिला टप्पा: ध्वनिक्षेपकावरून घोषणा करा -> दुसरा टप्पा: स्थानक रिकामे करा -> तिसरा टप्पा: CoE शी संपर्क साधा -> चौथा टप्पा: पोलिस बोलवा', 0, '', '');

-- Q105: C01-0006 Fire extinguisher PASS steps
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(105, 1, 'Pull safety pin -> Aim nozzle at base of fire -> Squeeze lever -> Sweep side to side', 'पहिला टप्पा: सेफ्टी पिन काढा -> दुसरा टप्पा: नोजल आगीच्या मुळाशी रोखा -> तिसरा टप्पा: लीव्हर दाबा -> चौथा टप्पा: दोन्ही बाजूंनी फवारा', 1, '', ''),
(105, 2, 'Aim nozzle at flames -> Squeeze lever -> Pull pin -> Sweep side to side', 'पहिला टप्पा: नोजल ज्वालांवर रोखा -> दुसरा टप्पा: लीव्हर दाबा -> तिसरा टप्पा: पिन काढा -> चौथा टप्पा: दोन्ही बाजूंनी फवारा', 0, '', ''),
(105, 3, 'Squeeze lever -> Pull pin -> Sweep side to side -> Aim nozzle at smoke', 'पहिला टप्पा: लीव्हर दाबा -> दुसरा टप्पा: पिन काढा -> तिसरा टप्पा: दोन्ही बाजूंनी फवारा -> चौथा टप्पा: नोजल धुरावर रोखा', 0, '', ''),
(105, 4, 'Pull pin -> Squeeze lever -> Aim at smoke -> Evacuate area', 'पहिला टप्पा: पिन काढा -> दुसरा टप्पा: लीव्हर दाबा -> तिसरा टप्पा: धुरावर रोखा -> चौथा टप्पा: क्षेत्र रिकामे करा', 0, '', '');

-- Q107: C02-0002 Fault to department matching
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(107, 1, 'Signalling -> S&T Dept; AFC gate flap -> AFC/Telecom; Track depression -> P-Way; Ticket printer jam -> Station Ops', 'सिग्नलिंग बिघाड -> एस आणि टी विभाग; AFC गेट फ्लॅप -> AFC/दूरसंचार; ट्रॅक खचणे -> पी-वे विभाग; तिकीट प्रिंटर -> स्थानक ऑपरेशन्स', 1, '', ''),
(107, 2, 'Signalling -> Rolling Stock; AFC gate -> Civil; Track depression -> Traction; Ticket printer -> Electrical', 'सिग्नलिंग बिघाड -> रोलिंग स्टॉक; AFC गेट -> सिव्हिल; ट्रॅक खचणे -> ट्रॅक्शन; तिकीट प्रिंटर -> विद्युत', 0, '', ''),
(107, 3, 'Signalling -> Civil; AFC gate -> Rolling Stock; Track depression -> Telecom; Ticket printer -> HR', 'सिग्नलिंग बिघाड -> सिव्हिल; AFC गेट -> रोलिंग स्टॉक; ट्रॅक खचणे -> दूरसंचार; तिकीट प्रिंटर -> मानव संसाधन', 0, '', ''),
(107, 4, 'Signalling -> Security; AFC gate -> Track; Track depression -> Signalling; Ticket printer -> Finance', 'सिग्नलिंग बिघाड -> सुरक्षा; AFC गेट -> ट्रॅक; ट्रॅक खचणे -> सिग्नलिंग; तिकीट प्रिंटर -> वित्त', 0, '', '');

-- Q125: C06-0002 Audio announcement
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(125, 1, 'Clear bilingual announcement stating 10-minute delay, technical cause, and sincere apology for inconvenience', '10 मिनिटांचा विलंब, तांत्रिक कारण आणि गैरसोयीबद्दल दिलगिरी व्यक्त करणारी स्पष्ट द्विभाषिक उद्घोषणा', 1, '', ''),
(125, 2, 'Short announcement stating trains are running late without duration or reason', 'कालावधी किंवा कारण न देता गाड्या उशिरा धावत असल्याची संक्षिप्त उद्घोषणा', 0, '', ''),
(125, 3, 'Informal broadcast asking passengers to wait indefinitely', 'प्रवाशांना अनिश्चित काळ थांबण्यास सांगणारी अनौपचारिक उद्घोषणा', 0, '', ''),
(125, 4, 'Announcement attributing delay to external municipal agencies', 'विभागीय चुका बाह्य यंत्रणांवर टाकणारी उद्घोषणा', 0, '', '');

-- Q126: C06-0003 Incident note
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(126, 1, 'Precise time, exact location, passenger status, immediate first aid rendered, floor dried/barricaded, and CCTV footage tagged', 'अचूक वेळ, नेमके ठिकाण, प्रवाशाची प्रकृती, दिलेला प्रथमोपचार, फरशी कोरडी करणे व बॅरिकेडिंग आणि CCTV फुटेज जतन', 1, '', ''),
(126, 2, 'Note stating passenger fell due to their own hurry without noting floor condition', 'फरशीच्या स्थितीचा उल्लेख न करता प्रवासी घाईत पडल्याची नोंद', 0, '', ''),
(126, 3, 'Generic report without date, time, passenger details, or immediate action taken', 'तारीख, वेळ, प्रवाशाचा तपशील किंवा केलेल्या कारवाईचा उल्लेख नसलेला सर्वसाधारण अहवाल', 0, '', ''),
(126, 4, 'Note requesting immediate budget approval for new floor tiles', 'नवीन फरशा बसवण्यासाठी थेट अर्थसंकल्प मंजुरी मागणारी नोंद', 0, '', '');

-- Q154: D04-0001 Headway calculation (66 mins / 11 trains = 6 mins)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(154, 1, '6.0 minutes headway', '6.0 मिनिटे हेडवे', 1, '', ''),
(154, 2, '5.0 minutes headway', '5.0 मिनिटे हेडवे', 0, '', ''),
(154, 3, '7.5 minutes headway', '7.5 मिनिटे हेडवे', 0, '', ''),
(154, 4, '11.0 minutes headway', '11.0 मिनिटे हेडवे', 0, '', '');

-- Q158: D05-0002 Fire confirmed sequence
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(158, 1, 'Trigger station fire alarm -> Notify OCC & Emergency Services -> Initiate passenger evacuation -> Isolate station ventilation', 'पहिला टप्पा: फायर अलार्म कार्यान्वित करा -> दुसरा टप्पा: OCC व आणीबाणी सेवांना कळवा -> तिसरा टप्पा: प्रवासी निष्क्रमण सुरू करा -> चौथा टप्पा: वायुवीजन वेगळे करा', 1, '', ''),
(158, 2, 'Wait for visual confirmation -> Close ticket booths -> Evacuate staff only -> Inform OCC', 'पहिला टप्पा: आगीची खात्री होण्याची वाट पहा -> दुसरा टप्पा: तिकीट खिडक्या बंद करा -> तिसरा टप्पा: फक्त कर्मचारी निष्क्रमण -> चौथा टप्पा: OCC ला कळवा', 0, '', ''),
(158, 3, 'Attempt to fight fire alone -> Delay evacuation -> Call media -> Inform train operator', 'पहिला टप्पा: एकट्याने आग विझवण्याचा प्रयत्न करा -> दुसरा टप्पा: निष्क्रमणास विलंब -> तिसरा टप्पा: प्रसारमाध्यमांना कॉल करा -> चौथा टप्पा: चालकाला सांगा', 0, '', ''),
(158, 4, 'Shut down entire electrical grid -> Silence fire alarms -> Evacuate platform 1 only', 'पहिला टप्पा: संपूर्ण विद्युत ग्रीड बंद करा -> दुसरा टप्पा: अलार्म शांत करा -> तिसरा टप्पा: फक्त प्लॅटफॉर्म 1 चे निष्क्रमण करा -> चौथा टप्पा: पोलिसांना बोलवा', 0, '', '');

-- Q161: D05-0005 Platform 2 out of use duration (45 mins)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(161, 1, '45 minutes', '45 मिनिटे', 1, '', ''),
(161, 2, '30 minutes', '30 मिनिटे', 0, '', ''),
(161, 3, '60 minutes', '60 मिनिटे', 0, '', ''),
(161, 4, '75 minutes', '75 मिनिटे', 0, '', '');

-- Q164: D06-0002 Revenue cash deposit (18450 + 6200 - 650 = 24000)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(164, 1, '₹24,000', '₹24,000', 1, '', ''),
(164, 2, '₹24,650', '₹24,650', 0, '', ''),
(164, 3, '₹29,000', '₹29,000', 0, '', ''),
(164, 4, '₹23,350', '₹23,350', 0, '', '');

-- Q176: D09-0002 Telecom systems matching
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(176, 1, 'TETRA: Train-to-controller radio; PAS: Passenger announcements; CCTV: Security surveillance; PIDS: Train arrival displays', 'TETRA: ट्रेन-नियंत्रक सुरक्षित रेडिओ; PAS: प्रवासी उद्घोषणा; CCTV: सुरक्षा पाळत; PIDS: गाडी आगमन दर्शक', 1, '', ''),
(176, 2, 'TETRA: Passenger internet; PAS: Signal interlocking; CCTV: Traction power; PIDS: Ticket fares', 'TETRA: प्रवासी इंटरनेट; PAS: सिग्नल इंटरलॉकिंग; CCTV: ट्रॅक्शन वीज; PIDS: तिकीट दर', 0, '', ''),
(176, 3, 'TETRA: Fare calculation; PAS: Train braking; CCTV: Track geometry; PIDS: Air conditioning', 'TETRA: तिकीट गणना; PAS: ट्रेन ब्रेकिंग; CCTV: ट्रॅक भूमिती; PIDS: वातानुकूलन', 0, '', ''),
(176, 4, 'TETRA: Station lighting; PAS: Escalator speed; CCTV: Revenue cash; PIDS: Fire alarm', 'TETRA: स्थानक प्रकाश; PAS: एस्केलेटर गती; CCTV: रोख महसूल; PIDS: फायर अलार्म', 0, '', '');

-- Q182: D11-0002 Rescue stalled lift steps
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(182, 1, 'Reassure passengers via intercom -> Isolate lift main power -> Verify car floor landing level -> Manually release landing doors', 'पहिला टप्पा: इंटरकॉमवरून प्रवाशांना धीर द्या -> दुसरा टप्पा: लिफ्टची मुख्य वीज खंडित करा -> तिसरा टप्पा: केबिनची मजल्यावरील पातळी तपासा -> चौथा टप्पा: हाताने दरवाजे उघडा', 1, '', ''),
(182, 2, 'Open shaft doors from roof -> Cut lift cables -> Lower escape ladder -> Pull passengers out', 'पहिला टप्पा: छतावरून दरवाजे उघडा -> दुसरा टप्पा: केबल्स कापा -> तिसरा टप्पा: शिडी सोडा -> चौथा टप्पा: प्रवाशांना बाहेर काढा', 0, '', ''),
(182, 3, 'Pry open car doors with crowbar -> Restore high voltage power -> Instruct passengers to jump', 'पहिला टप्पा: पहारीने दरवाजा उचकटून उघडा -> दुसरा टप्पा: उच्च दाब वीज सुरू करा -> तिसरा टप्पा: प्रवाशांना उडी मारण्यास सांगा', 0, '', ''),
(182, 4, 'Wait without passenger communication -> Switch off ventilation -> Inform external agency only', 'पहिला टप्पा: संवाद न साधता वाट पहा -> दुसरा टप्पा: वायुवीजन बंद करा -> तिसरा टप्पा: बाह्य संस्थेस कळवा', 0, '', '');

-- Q183: D11-0003 E&M systems matching
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(183, 1, 'HVAC: Station temperature & tunnel ventilation; SCADA: Remote power monitoring; Fire Alarm: Smoke detection; Pumps: Station dewatering', 'HVAC: स्थानक तापमान व बोगदा वायुवीजन; SCADA: दूरस्थ विद्युत नियंत्रण; फायर अलार्म: धूर शोध व चेतावणी; पंप: स्थानक निचरा व्यवस्था', 1, '', ''),
(183, 2, 'HVAC: Track alignment; SCADA: Ticket vending; Fire Alarm: Train traction; Pumps: Radio voice', 'HVAC: ट्रॅक संरेखन; SCADA: तिकीट विक्री; फायर अलार्म: ट्रेन ट्रॅक्शन; पंप: रेडिओ संभाषण', 0, '', ''),
(183, 3, 'HVAC: Fare collection; SCADA: Signal clearance; Fire Alarm: Lift cables; Pumps: CCTV video', 'HVAC: भाडे वसुली; SCADA: सिग्नल क्लिअरन्स; फायर अलार्म: लिफ्ट केबल; पंप: CCTV व्हिडिओ', 0, '', ''),
(183, 4, 'HVAC: Wheel profiling; SCADA: Intercom; Fire Alarm: Passenger screening; Pumps: Track ballast', 'HVAC: चाक प्रोफाइलिंग; SCADA: इंटरकॉम; फायर अलार्म: प्रवासी तपासणी; पंप: ट्रॅक बॅलास्ट', 0, '', '');

-- Q188: D13-0001 Electrical equipment isolation steps
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(188, 1, 'Isolate supply -> Lock Out Tag Out (LOTO) -> Prove dead using calibrated detector -> Apply temporary earth discharge', 'पहिला टप्पा: वीजपुरवठा खंडित करा -> दुसरा टप्पा: LOTO कुलूप व टॅग लावा -> तिसरा टप्पा: तपासणी यंत्राने वीज नसल्याची खात्री करा -> चौथा टप्पा: तात्पुरती अर्थिंग जोडा', 1, '', ''),
(188, 2, 'Apply temporary earth -> Start work -> Isolate supply -> Check with detector', 'पहिला टप्पा: तात्पुरती अर्थिंग जोडा -> दुसरा टप्पा: काम सुरू करा -> तिसरा टप्पा: वीजपुरवठा खंडित करा -> चौथा टप्पा: यंत्राने तपासा', 0, '', ''),
(188, 3, 'Prove dead with detector -> Remove LOTO tags -> Start work -> Isolate supply', 'पहिला टप्पा: यंत्राने वीज तपासा -> दुसरा टप्पा: टॅग काढा -> तिसरा टप्पा: काम सुरू करा -> चौथा टप्पा: वीजपुरवठा खंडित करा', 0, '', ''),
(188, 4, 'Isolate supply -> Start work immediately -> Verify with multimeter -> Apply tags', 'पहिला टप्पा: वीजपुरवठा खंडित करा -> दुसरा टप्पा: ताबडतोब काम सुरू करा -> तिसरा टप्पा: मल्टिमीटरने तपासा -> चौथा टप्पा: टॅग लावा', 0, '', '');

-- Q192: D14-0001 MDBF (1250000 / 50 = 25000 km)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(192, 1, '25,000 km', '25,000 किमी', 1, '', ''),
(192, 2, '50,000 km', '50,000 किमी', 0, '', ''),
(192, 3, '12,500 km', '12,500 किमी', 0, '', ''),
(192, 4, '20,000 km', '20,000 किमी', 0, '', '');

-- Q193: D14-0002 MTTR (10 hours / 5 failures = 2 hours)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(193, 1, '2.0 hours', '2.0 तास', 1, '', ''),
(193, 2, '0.5 hours', '0.5 तास', 0, '', ''),
(193, 3, '5.0 hours', '5.0 तास', 0, '', ''),
(193, 4, '1.5 hours', '1.5 तास', 0, '', '');

-- Q198: D16-0001 SPI (80 / 100 = 0.80)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(198, 1, '0.80', '0.80', 1, '', ''),
(198, 2, '1.25', '1.25', 0, '', ''),
(198, 3, '0.20', '0.20', 0, '', ''),
(198, 4, '1.00', '1.00', 0, '', '');

-- Q204: D18-0001 Hierarchy of controls
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(204, 1, 'Elimination -> Substitution -> Engineering Controls -> Administrative Controls -> Personal Protective Equipment (PPE)', 'पहिला टप्पा: धोका पूर्णपणे नष्ट करणे -> दुसरा टप्पा: पर्यायी सुरक्षित पद्धत -> तिसरा टप्पा: अभियांत्रिकी नियंत्रण -> चौथा टप्पा: प्रशासकीय नियंत्रण -> पाचवा टप्पा: वैयक्तिक सुरक्षा साधने (PPE)', 1, '', ''),
(204, 2, 'PPE -> Administrative Controls -> Engineering Controls -> Substitution -> Elimination', 'वैयक्तिक सुरक्षा साधने -> प्रशासकीय नियंत्रण -> अभियांत्रिकी नियंत्रण -> पर्यायी पद्धत -> धोका नष्ट करणे', 0, '', ''),
(204, 3, 'Administrative Controls -> PPE -> Elimination -> Engineering Controls -> Substitution', 'प्रशासकीय नियंत्रण -> वैयक्तिक सुरक्षा साधने -> धोका नष्ट करणे -> अभियांत्रिकी नियंत्रण -> पर्यायी पद्धत', 0, '', ''),
(204, 4, 'Engineering Controls -> Elimination -> PPE -> Substitution -> Administrative Controls', 'अभियांत्रिकी नियंत्रण -> धोका नष्ट करणे -> वैयक्तिक सुरक्षा साधने -> पर्यायी पद्धत -> प्रशासकीय नियंत्रण', 0, '', '');

-- Q208: D19-0002 Straight-line depreciation ((1000000 - 100000) / 9 = 100000)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(208, 1, '₹1,00,000 per year', '₹1,00,000 प्रति वर्ष', 1, '', ''),
(208, 2, '₹1,11,111 per year', '₹1,11,111 प्रति वर्ष', 0, '', ''),
(208, 3, '₹90,000 per year', '₹90,000 प्रति वर्ष', 0, '', ''),
(208, 4, '₹1,20,000 per year', '₹1,20,000 प्रति वर्ष', 0, '', '');

-- Q210: D20-0001 Revised Estimate (30 + 12 = 42 crore)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(210, 1, '₹42 crore', '₹42 कोटी', 1, '', ''),
(210, 2, '₹50 crore', '₹50 कोटी', 0, '', ''),
(210, 3, '₹38 crore', '₹38 कोटी', 0, '', ''),
(210, 4, '₹45 crore', '₹45 कोटी', 0, '', '');

-- Q213: D21-0001 CGST amount (9% of 50000 = 4500)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(213, 1, '₹4,500', '₹4,500', 1, '', ''),
(213, 2, '₹9,000', '₹9,000', 0, '', ''),
(213, 3, '₹4,000', '₹4,000', 0, '', ''),
(213, 4, '₹5,000', '₹5,000', 0, '', '');

-- Q214: D21-0002 TDS 194C (2% of 1000000 = 20000)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(214, 1, '₹20,000', '₹20,000', 1, '', ''),
(214, 2, '₹10,000', '₹10,000', 0, '', ''),
(214, 3, '₹40,000', '₹40,000', 0, '', ''),
(214, 4, '₹2,000', '₹2,000', 0, '', '');

-- Q229: D27-0001 EOQ (sqrt((2 * 1200 * 100) / 24) = 100)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(229, 1, '100 units', '100 नग', 1, '', ''),
(229, 2, '50 units', '50 नग', 0, '', ''),
(229, 3, '200 units', '200 नग', 0, '', ''),
(229, 4, '150 units', '150 नग', 0, '', '');

-- Q237: D30-0001 RTI normal timeframe (30 days)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(237, 1, '30 days', '30 दिवस', 1, '', ''),
(237, 2, '15 days', '15 दिवस', 0, '', ''),
(237, 3, '45 days', '45 दिवस', 0, '', ''),
(237, 4, '60 days', '60 दिवस', 0, '', '');

-- Q238: D30-0002 RTI life or liberty timeframe (48 hours)
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(238, 1, '48 hours', '48 तास', 1, '', ''),
(238, 2, '24 hours', '24 तास', 0, '', ''),
(238, 3, '72 hours', '72 तास', 0, '', ''),
(238, 4, '12 hours', '12 तास', 0, '', '');

-- Q240: D30-0004 Official file note structure
INSERT INTO question_option (question_id, ord, text_en, text_mr, correct, match_en, match_mr) VALUES
(240, 1, 'Clear note detailing training objective, 30 participants, CoE venue, curriculum modules, budgetary estimate, and seeking administrative approval', 'प्रशिक्षणाचा उद्देश, 30 प्रशिक्षणार्थी, CoE स्थान, अभ्यासक्रम, अंदाजित खर्च आणि सक्षम प्राधिकाऱ्यांची प्रशासकीय मंजुरी मागणारी परिपूर्ण अधिकृत टिप्पणी', 1, '', ''),
(240, 2, 'Informal email requesting oral permission without budget or venue details', 'खर्च किंवा ठिकाणाचा उल्लेख नसलेला व केवळ तोंडी परवानगी मागणारा अनौपचारिक ई-मेल', 0, '', ''),
(240, 3, 'Brief note stating training is conducted tomorrow without prior sanction', 'पूर्वपरवानगी न घेता दुसऱ्या दिवशी प्रशिक्षण आयोजित केल्याचे सांगणारी संक्षिप्त नोंद', 0, '', ''),
(240, 4, 'Letter directly sent to external fire department without internal administrative sanction', 'अंतर्गत प्रशासकीय मंजुरी न घेता बाह्य अग्निशमन विभागाला थेट पाठवलेले पत्र', 0, '', '');
