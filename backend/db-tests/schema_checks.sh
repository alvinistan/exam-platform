#!/usr/bin/env bash
# Verifies that key business rules are enforced by the schema itself.
# Usage: PGHOST=/tmp PGPORT=55432 PGUSER=postgres ./schema_checks.sh   (databases already migrated)
set -u
pass=0; fail=0
ok()   { if psql -d "$1" -q -v ON_ERROR_STOP=1 -c "$3" >/dev/null 2>&1; then echo "PASS  $2"; pass=$((pass+1)); else echo "FAIL  $2 (expected success)"; fail=$((fail+1)); fi; }
deny() { if psql -d "$1" -q -v ON_ERROR_STOP=1 -c "$3" >/dev/null 2>&1; then echo "FAIL  $2 (expected rejection)"; fail=$((fail+1)); else echo "PASS  $2"; pass=$((pass+1)); fi; }

U1=00000000-0000-0000-0000-000000000001
C1=10000000-0000-0000-0000-000000000001
E1=20000000-0000-0000-0000-000000000001
E2=20000000-0000-0000-0000-000000000002
S1=30000000-0000-0000-0000-000000000001; M1=31000000-0000-0000-0000-000000000001; T1=32000000-0000-0000-0000-000000000001
Q1=40000000-0000-0000-0000-000000000001; V1=41000000-0000-0000-0000-000000000001

echo "== catalog"
ok   catalog "create category"            "INSERT INTO catalog.exam_category (id,name,slug) VALUES ('$C1','Language tests','language-tests')"
ok   catalog "create exam"                "INSERT INTO catalog.exam (id,category_id,title,slug,created_by,updated_by) VALUES ('$E1','$C1','IELTS Academic','ielts-academic','$U1','$U1')"
deny catalog "duplicate slug rejected"    "INSERT INTO catalog.exam (id,category_id,title,slug,created_by,updated_by) VALUES ('$E2','$C1','Other','ielts-academic','$U1','$U1')"
deny catalog "invalid slug format rejected" "INSERT INTO catalog.exam (id,category_id,title,slug,created_by,updated_by) VALUES ('$E2','$C1','Other','IELTS Academic!','$U1','$U1')"
ok   catalog "rename slug"                "UPDATE catalog.exam SET slug='ielts-academic-2026' WHERE id='$E1'"
ok   catalog "old slug kept for redirect" "DO \$\$BEGIN IF NOT EXISTS (SELECT 1 FROM catalog.exam_slug_history WHERE slug='ielts-academic' AND exam_id='$E1') THEN RAISE EXCEPTION 'missing'; END IF; END\$\$"
deny catalog "retired slug can't be reused by another exam" "INSERT INTO catalog.exam (id,category_id,title,slug,created_by,updated_by) VALUES ('$E2','$C1','Other','ielts-academic','$U1','$U1')"
deny catalog "published exam needs published_at" "UPDATE catalog.exam SET status='PUBLISHED' WHERE id='$E1'"
deny catalog "difficulty mix must total 100" "INSERT INTO catalog.exam_mode_config (exam_id,mode,enabled,mix_simple_pct,mix_medium_pct,mix_hard_pct) VALUES ('$E1','PRACTICE',true,50,50,10)"
deny catalog "mock needs a time limit"    "INSERT INTO catalog.exam_mode_config (exam_id,mode,enabled) VALUES ('$E1','MOCK',true)"
ok   catalog "valid mock config"          "INSERT INTO catalog.exam_mode_config (exam_id,mode,enabled,default_count,min_count,max_count,time_limit_seconds) VALUES ('$E1','MOCK',true,40,40,40,3600)"
ok   catalog "content tree"               "INSERT INTO catalog.subject (id,title) VALUES ('$S1','Reading'); INSERT INTO catalog.module (id,subject_id,title) VALUES ('$M1','$S1','Reading skills'); INSERT INTO catalog.topic (id,module_id,title) VALUES ('$T1','$M1','True / False / Not given')"
deny catalog "topic can't be its own prerequisite" "INSERT INTO catalog.topic_prerequisite VALUES ('$T1','$T1')"
ok   catalog "draft question + version"   "INSERT INTO bank_main.question (id,topic_id,created_by,updated_by) VALUES ('$Q1','$T1','$U1','$U1'); INSERT INTO bank_main.question_version (id,question_id,version_no,answer_type,stem_html,stem_text,difficulty,est_seconds,created_by) VALUES ('$V1','$Q1',1,'SINGLE','<p>Q</p>','Q','MEDIUM',75,'$U1')"
deny catalog "solving time outside 10-600 s rejected" "INSERT INTO bank_main.question_version (id,question_id,version_no,answer_type,stem_html,stem_text,difficulty,est_seconds,created_by) VALUES (gen_random_uuid(),'$Q1',2,'SINGLE','<p>Q</p>','Q','MEDIUM',5,'$U1')"
ok   catalog "draft options editable"     "INSERT INTO bank_main.question_option (id,version_id,label,body_html,is_correct) VALUES (gen_random_uuid(),'$V1','A','Dockerfile',false),(gen_random_uuid(),'$V1','B','Kubernetes',true); UPDATE bank_main.question_option SET body_html='Docker file' WHERE version_id='$V1' AND label='A'"
deny catalog "correct option can't carry a misconception" "INSERT INTO bank_main.question_option (id,version_id,label,body_html,is_correct,misconception_id) VALUES (gen_random_uuid(),'$V1','C','x',true,gen_random_uuid())"
ok   catalog "freeze version on publish"  "UPDATE bank_main.question_version SET frozen_at=now() WHERE id='$V1'"
deny catalog "frozen version can't change" "UPDATE bank_main.question_version SET stem_html='<p>edited</p>' WHERE id='$V1'"
deny catalog "frozen version options can't change" "UPDATE bank_main.question_option SET body_html='edited' WHERE version_id='$V1'"
deny catalog "frozen version can't get new options" "INSERT INTO bank_main.question_option (id,version_id,label,body_html,is_correct) VALUES (gen_random_uuid(),'$V1','D','x',false)"
ok   catalog "trial role exists"          "SET ROLE catalog_trial_reader; SELECT count(*) FROM bank_trial.question; RESET ROLE"
deny catalog "trial role can't read main bank" "SET ROLE catalog_trial_reader; SELECT count(*) FROM bank_main.question"
ok   catalog "audit insert"               "INSERT INTO catalog.audit_event (id,actor_id,action,target_type) VALUES (gen_random_uuid(),'$U1','EXAM_CREATED','EXAM')"
deny catalog "audit is append-only"       "DELETE FROM catalog.audit_event"
AP="INSERT INTO catalog.ai_provenance (generated_question_id,bank,question_id,request_id,topic_name,curriculum,evidence,writer_model,writer_prompt,check_status,answer_source,sent_by"
AEV='[{"title":"Coursebook","pageFrom":1,"pageTo":2}]'
ok   catalog "an AI draft the check agreed with" "$AP) VALUES (gen_random_uuid(),'MAIN','$Q1',gen_random_uuid(),'Cells','Biology','$AEV','GPT','generate-mcq-v2','PASS','WRITER','$U1')"
ok   catalog "an AI draft an admin settled"     "$AP) VALUES (gen_random_uuid(),'TRIAL',gen_random_uuid(),gen_random_uuid(),'Cells','Biology','$AEV','GPT','generate-mcq-v2','NEEDS_REVIEW','ADMIN','$U1')"
deny catalog "an unconfirmed AI answer"         "$AP) VALUES (gen_random_uuid(),'MAIN',gen_random_uuid(),gen_random_uuid(),'Cells','Biology','$AEV','GPT','generate-mcq-v2','NEEDS_REVIEW','WRITER','$U1')"
deny catalog "an AI draft with no pages"        "$AP) VALUES (gen_random_uuid(),'MAIN',gen_random_uuid(),gen_random_uuid(),'Cells','Biology','[]','GPT','generate-mcq-v2','PASS','WRITER','$U1')"
deny catalog "one question, two AI records"     "$AP) VALUES (gen_random_uuid(),'MAIN','$Q1',gen_random_uuid(),'Cells','Biology','$AEV','GPT','generate-mcq-v2','PASS','WRITER','$U1')"
deny catalog "a reviewer without a time"        "UPDATE catalog.ai_provenance SET reviewed_by='$U1' WHERE question_id='$Q1'"
deny catalog "sent back without a note"         "UPDATE catalog.ai_provenance SET needs_changes=true WHERE question_id='$Q1'"
ok   catalog "sent back with a note"            "UPDATE catalog.ai_provenance SET needs_changes=true, review_note='Option C is also right.', reviewed_by='$U1', reviewed_at=now() WHERE question_id='$Q1'"

echo "== assessment"
A1=50000000-0000-0000-0000-000000000001; A2=50000000-0000-0000-0000-000000000002
ok   assessment "start mock attempt"      "INSERT INTO attempt (id,student_id,exam_id,mode,bank,access_reason,config_snapshot,expires_at,idempotency_key) VALUES ('$A1','$U1','$E1','MOCK','MAIN','SUBSCRIPTION','{}',now()+interval '1 hour','k1')"
deny assessment "second active mock for same exam rejected (TM-4)" "INSERT INTO attempt (id,student_id,exam_id,mode,bank,access_reason,config_snapshot,expires_at,idempotency_key) VALUES ('$A2','$U1','$E1','MOCK','MAIN','SUBSCRIPTION','{}',now()+interval '1 hour','k2')"
deny assessment "same idempotency key rejected" "INSERT INTO attempt (id,student_id,exam_id,mode,bank,access_reason,config_snapshot,idempotency_key) VALUES ('$A2','$U1','$E2','PRACTICE','MAIN','SUBSCRIPTION','{}','k1')"
deny assessment "mock without expiry rejected" "INSERT INTO attempt (id,student_id,exam_id,mode,bank,access_reason,config_snapshot,idempotency_key) VALUES ('$A2','$U1','$E2','MOCK','MAIN','SUBSCRIPTION','{}','k3')"
deny assessment "single-answer needs exactly one key" "INSERT INTO attempt_question (attempt_id,position,question_id,question_version_id,topic_id,difficulty,est_seconds,answer_type,option_order,correct_labels,marks) VALUES ('$A1',1,'$Q1','$V1','$T1','MEDIUM',75,'SINGLE','{B,A,D,C}','{A,B}',1)"
ok   assessment "fixed question set"      "INSERT INTO attempt_question (attempt_id,position,question_id,question_version_id,topic_id,difficulty,est_seconds,answer_type,option_order,correct_labels,marks) VALUES ('$A1',1,'$Q1','$V1','$T1','MEDIUM',75,'SINGLE','{B,A,D,C}','{B}',1)"
deny assessment "same question twice in attempt rejected (SG-6)" "INSERT INTO attempt_question (attempt_id,position,question_id,question_version_id,topic_id,difficulty,est_seconds,answer_type,option_order,correct_labels,marks) VALUES ('$A1',2,'$Q1','$V1','$T1','MEDIUM',75,'SINGLE','{A,B,C,D}','{B}',1)"
deny assessment "response to a question not in the attempt rejected" "INSERT INTO response (attempt_id,position,selected_labels) VALUES ('$A1',9,'{A}')"
ok   assessment "save response"           "INSERT INTO response (attempt_id,position,selected_labels) VALUES ('$A1',1,'{A}')"
deny assessment "scored without score rejected" "UPDATE attempt SET status='SCORED' WHERE id='$A1'"
ok   assessment "score attempt"           "UPDATE attempt SET status='SCORED', finish_reason='SUBMITTED', finished_at=now(), score=0, max_score=1 WHERE id='$A1'"
ok   assessment "new mock allowed after scoring" "INSERT INTO attempt (id,student_id,exam_id,mode,bank,access_reason,config_snapshot,expires_at,idempotency_key) VALUES ('$A2','$U1','$E1','MOCK','MAIN','SUBSCRIPTION','{}',now()+interval '1 hour','k2')"

echo "== learning"
ok   learning "record answer"            "INSERT INTO answer_history (student_id,attempt_id,exam_id,mode,topic_id,question_id,question_version_id,difficulty,outcome,answered_at) VALUES ('$U1','$A1','$E1','MOCK','$T1','$Q1','$V1','MEDIUM','INCORRECT',now())"
deny learning "same attempt/question twice rejected (idempotent)" "INSERT INTO answer_history (student_id,attempt_id,exam_id,mode,topic_id,question_id,question_version_id,difficulty,outcome,answered_at) VALUES ('$U1','$A1','$E1','MOCK','$T1','$Q1','$V1','MEDIUM','CORRECT',now())"
deny learning "history is append-only"  "UPDATE answer_history SET outcome='CORRECT'"
ok   learning "pending recommendation"   "INSERT INTO recommendation (id,student_id,exam_id,type,topic_ids,question_count,reason,evidence) VALUES (gen_random_uuid(),'$U1','$E1','TARGETED','{$T1}',10,'4 of last 10 correct','{}')"
deny learning "only one pending recommendation per exam" "INSERT INTO recommendation (id,student_id,exam_id,type,topic_ids,question_count,reason,evidence) VALUES (gen_random_uuid(),'$U1','$E1','BALANCED','{$T1}',10,'x','{}')"
deny learning "level outside 1-3 rejected" "INSERT INTO topic_mastery (student_id,topic_id,exam_id,level) VALUES ('$U1','$T1','$E1',4)"

echo "== billing"
P1=60000000-0000-0000-0000-000000000001; X1=61000000-0000-0000-0000-000000000001
ok   billing "count a free attempt"       "INSERT INTO free_attempt_use (attempt_id,student_id,exam_id,mode) VALUES ('$X1','$U1','$P1','MOCK')"
deny billing "an attempt counts once"     "INSERT INTO free_attempt_use (attempt_id,student_id,exam_id,mode) VALUES ('$X1','$U1','$P1','PRACTICE')"
deny billing "unknown mode rejected"      "INSERT INTO free_attempt_use (attempt_id,student_id,exam_id,mode) VALUES ('$P1','$U1','$P1','SPEED')"
deny billing "plan duration must be 1/3/6/12" "INSERT INTO subscription_plan (id,code,name,duration_months,price_lkr_minor) VALUES ('$P1','p2','Two months',2,1000)"
deny billing "plan needs a price"         "INSERT INTO subscription_plan (id,code,name,duration_months) VALUES (gen_random_uuid(),'np','No price',1)"
deny billing "plan scope must be known"   "INSERT INTO subscription_plan (id,code,name,duration_months,price_usd_minor,scope_type) VALUES (gen_random_uuid(),'sc','Scope',1,1500,'SUBJECT')"
deny billing "negative attempt limit rejected" "INSERT INTO subscription_plan (id,code,name,duration_months,price_usd_minor,limit_mock) VALUES (gen_random_uuid(),'lm','Limit',1,1500,-1)"
ok   billing "create plan"                "INSERT INTO subscription_plan (id,code,name,duration_months,price_lkr_minor,price_usd_minor,active,scope_type,limit_mock) VALUES ('$P1','m6','6 months',6,450000,2000,true,'EXAM',8)"
ok   billing "plan covers an exam"        "INSERT INTO plan_exam (plan_id,exam_id) VALUES ('$P1','$U1')"
deny billing "payment needs the plan copied" "INSERT INTO payment_transaction (id,student_id,plan_id,provider,idempotency_key,amount_minor,currency) VALUES (gen_random_uuid(),'$U1','$P1','PAYHERE','ik0',450000,'LKR')"
deny billing "unknown payment provider rejected" "INSERT INTO payment_transaction (id,student_id,plan_id,plan_name,duration_months,provider,idempotency_key,amount_minor,currency) VALUES (gen_random_uuid(),'$U1','$P1','6 months',6,'SANDBOX','ik9',450000,'LKR')"
ok   billing "pending payment"            "INSERT INTO payment_transaction (id,student_id,plan_id,plan_name,duration_months,provider,provider_ref,idempotency_key,amount_minor,currency) VALUES ('$X1','$U1','$P1','6 months',6,'PAYHERE','cs_1','ik1',450000,'LKR')"
deny billing "duplicate checkout key rejected" "INSERT INTO payment_transaction (id,student_id,plan_id,plan_name,duration_months,provider,idempotency_key,amount_minor,currency) VALUES (gen_random_uuid(),'$U1','$P1','6 months',6,'PAYHERE','ik1',450000,'LKR')"
ok   billing "record webhook once"        "INSERT INTO webhook_event (provider,provider_event_id,event_type,payload_sha256) VALUES ('SANDBOX','evt_1','payment.succeeded','\\x00')"
deny billing "duplicate webhook rejected" "INSERT INTO webhook_event (provider,provider_event_id,event_type,payload_sha256) VALUES ('SANDBOX','evt_1','payment.succeeded','\\x00')"
ok   billing "activate subscription"      "INSERT INTO subscription (id,student_id,plan_id,transaction_id,status,starts_at,ends_at) VALUES (gen_random_uuid(),'$U1','$P1','$X1','ACTIVE',now(),now()+interval '6 months')"
deny billing "one payment can't create two periods" "INSERT INTO subscription (id,student_id,plan_id,transaction_id,status,starts_at,ends_at) VALUES (gen_random_uuid(),'$U1','$P1','$X1','ACTIVE',now(),now()+interval '6 months')"
deny billing "manual entitlement needs granted_by" "INSERT INTO entitlement (id,student_id,source,starts_at,ends_at) VALUES (gen_random_uuid(),'$U1','MANUAL',now(),now()+interval '1 day')"
deny billing "revocation needs a reason"  "INSERT INTO entitlement (id,student_id,source,granted_by,starts_at,ends_at,revoked_at) VALUES (gen_random_uuid(),'$U1','MANUAL','$U1',now(),now()+interval '1 day',now())"
deny billing "sale price needs its dates"  "UPDATE subscription_plan SET sale_price_lkr_minor=300000 WHERE id='$P1'"
ok   billing "plan on sale"               "UPDATE subscription_plan SET sale_price_lkr_minor=300000, sale_starts_at=now(), sale_ends_at=now()+interval '7 days' WHERE id='$P1'"
deny billing "code must be capitals"      "INSERT INTO discount_code (id,code,percent_off,starts_at,ends_at) VALUES (gen_random_uuid(),'launch',10,now(),now()+interval '1 day')"
deny billing "code is a percent or an amount" "INSERT INTO discount_code (id,code,percent_off,amount_off_lkr_minor,starts_at,ends_at) VALUES (gen_random_uuid(),'BOTH',10,1000,now(),now()+interval '1 day')"
deny billing "percent above 100 rejected" "INSERT INTO discount_code (id,code,percent_off,starts_at,ends_at) VALUES (gen_random_uuid(),'MORE',101,now(),now()+interval '1 day')"
ok   billing "create discount code"       "INSERT INTO discount_code (id,code,percent_off,starts_at,ends_at) VALUES (gen_random_uuid(),'LAUNCH',100,now(),now()+interval '1 day')"
deny billing "duplicate code rejected"    "INSERT INTO discount_code (id,code,amount_off_usd_minor,starts_at,ends_at) VALUES (gen_random_uuid(),'LAUNCH',500,now(),now()+interval '1 day')"
ok   billing "free payment with a code"   "INSERT INTO payment_transaction (id,student_id,plan_id,plan_name,duration_months,provider,idempotency_key,amount_minor,currency,list_price_minor,discount_minor,discount_code_id) SELECT gen_random_uuid(),'$U1','$P1','6 months',6,'FREE','ikfree',0,'LKR',450000,450000,id FROM discount_code WHERE code='LAUNCH'"
deny billing "negative discount rejected" "INSERT INTO payment_transaction (id,student_id,plan_id,plan_name,duration_months,provider,idempotency_key,amount_minor,currency,discount_minor) VALUES (gen_random_uuid(),'$U1','$P1','6 months',6,'PAYHERE','ikneg',1000,'LKR',-1)"
deny billing "campaign for everyone needs an end" "INSERT INTO campaign (id,name,scope_type,audience,starts_at,created_by) VALUES (gen_random_uuid(),'Week','ALL','ALL',now(),'$U1')"
ok   billing "campaign for chosen students" "INSERT INTO campaign (id,name,scope_type,audience,starts_at,duration_months,created_by) VALUES ('$X1','Gift','ALL','SELECTED',now(),3,'$U1')"
ok   billing "campaign access"            "INSERT INTO entitlement (id,student_id,source,campaign_id,granted_by,grant_reason,starts_at,ends_at) VALUES (gen_random_uuid(),'$U1','CAMPAIGN','$X1','$U1','Campaign: Gift',now(),now()+interval '3 months')"
deny billing "campaign access given once per student" "INSERT INTO entitlement (id,student_id,source,campaign_id,granted_by,grant_reason,starts_at,ends_at) VALUES (gen_random_uuid(),'$U1','CAMPAIGN','$X1','$U1','Campaign: Gift',now(),now()+interval '3 months')"
T1=62000000-0000-0000-0000-000000000001
ok   billing "paid payment to refund"     "INSERT INTO payment_transaction (id,student_id,plan_id,plan_name,duration_months,provider,idempotency_key,amount_minor,currency,status) VALUES ('$T1','$U1','$P1','6 months',6,'PAYHERE','ikrefund',450000,'LKR','SUCCEEDED')"
ok   billing "partial refund"             "INSERT INTO refund (id,transaction_id,amount_minor,currency,reason,method,status,stop_access,created_by) VALUES (gen_random_uuid(),'$T1',200000,'LKR','Asked within 7 days','MANUAL','SUCCEEDED',false,'$U1')"
deny billing "refunds can't exceed the payment" "INSERT INTO refund (id,transaction_id,amount_minor,currency,reason,method,status,stop_access,created_by) VALUES (gen_random_uuid(),'$T1',250001,'LKR','Too much','MANUAL','PENDING',false,'$U1')"
ok   billing "a failed refund doesn't count" "INSERT INTO refund (id,transaction_id,amount_minor,currency,reason,method,status,stop_access,created_by) VALUES (gen_random_uuid(),'$T1',450000,'LKR','PayHere refused','PAYHERE_API','FAILED',false,'$U1')"
ok   billing "refund the rest"            "INSERT INTO refund (id,transaction_id,amount_minor,currency,reason,method,status,stop_access,created_by) VALUES (gen_random_uuid(),'$T1',250000,'LKR','The rest','PAYHERE_API','PENDING',true,'$U1')"
deny billing "refund in another currency" "INSERT INTO refund (id,transaction_id,amount_minor,currency,reason,method,status,stop_access,created_by) VALUES (gen_random_uuid(),'$T1',1,'USD','Wrong currency','MANUAL','FAILED',false,'$U1')"
deny billing "refund needs a reason"      "INSERT INTO refund (id,transaction_id,amount_minor,currency,reason,method,status,stop_access,created_by) VALUES (gen_random_uuid(),'$T1',1,'LKR','','MANUAL','FAILED',false,'$U1')"
deny billing "refund method must be known" "INSERT INTO refund (id,transaction_id,amount_minor,currency,reason,method,status,stop_access,created_by) VALUES (gen_random_uuid(),'$T1',1,'LKR','Bank','CASH','FAILED',false,'$U1')"
deny billing "audit is append-only"       "INSERT INTO audit_event (id,action,target_type) VALUES (gen_random_uuid(),'X','Y'); UPDATE audit_event SET action='Z'"

echo "== identity"
ok   identity "create user"               "INSERT INTO app_user (id,google_subject,email,display_name) VALUES ('$U1','g-1','Amaya@Example.com','Amaya')"
deny identity "email unique, case-insensitive" "INSERT INTO app_user (id,google_subject,email,display_name) VALUES (gen_random_uuid(),'g-2','amaya@example.com','Other')"
deny identity "unknown role rejected"     "INSERT INTO user_role (user_id,role) VALUES ('$U1','SUPERUSER')"
ok   identity "grant student role"        "INSERT INTO user_role (user_id,role) VALUES ('$U1','STUDENT')"
ok   identity "grant reviewer role"       "INSERT INTO user_role (user_id,role) VALUES ('$U1','REVIEWER')"
deny identity "admin bootstrap runs once" "INSERT INTO admin_bootstrap (email) VALUES ('a@x.com'); INSERT INTO admin_bootstrap (email) VALUES ('b@x.com')"

echo "== knowledge"
J1=70000000-0000-0000-0000-000000000001
ok   knowledge "vector type and distance"  "DO \$\$BEGIN IF ('[1,2,3]'::vector <-> '[1,2,4]'::vector) <> 1 THEN RAISE EXCEPTION 'wrong distance'; END IF; END\$\$"
ok   knowledge "queue a job"               "INSERT INTO job (id,type,idempotency_key) VALUES ('$J1','DOCUMENT_PROCESSING','material-1:v1')"
deny knowledge "same work queued twice"    "INSERT INTO job (id,type,idempotency_key) VALUES (gen_random_uuid(),'DOCUMENT_PROCESSING','material-1:v1')"
deny knowledge "job type format"           "INSERT INTO job (id,type,idempotency_key) VALUES (gen_random_uuid(),'document processing','k')"
deny knowledge "running job needs a lease" "UPDATE job SET status='RUNNING' WHERE id='$J1'"
deny knowledge "finished job needs finished_at" "UPDATE job SET status='SUCCEEDED' WHERE id='$J1'"
deny knowledge "queued job can't have finished_at" "UPDATE job SET finished_at=now() WHERE id='$J1'"
deny knowledge "max attempts capped at 10" "UPDATE job SET max_attempts=11 WHERE id='$J1'"
ok   knowledge "claim with a lease"        "UPDATE job SET status='RUNNING', locked_by='w1', locked_until=now()+interval '10 minutes', attempts=1 WHERE id='$J1'"
ok   knowledge "finish"                    "UPDATE job SET status='SUCCEEDED', finished_at=now(), locked_by=NULL, locked_until=NULL WHERE id='$J1'"

echo "== knowledge: material library"
C1=71000000-0000-0000-0000-000000000001
M1=72000000-0000-0000-0000-000000000001
SHA=$(printf 'a%.0s' $(seq 1 64))
ok   knowledge "add a curriculum"            "INSERT INTO curriculum (id,board,level,subject,subject_code) VALUES ('$C1','Cambridge International','AS & A Level','Biology','9700')"
deny knowledge "same curriculum, other case" "INSERT INTO curriculum (id,board,level,subject,subject_code) VALUES (gen_random_uuid(),' cambridge international','as & a level','BIOLOGY','9700')"
ok   knowledge "add a material"              "INSERT INTO material (id,curriculum_id,title,material_type,source,licence) VALUES ('$M1','$C1','Coursebook','TEXTBOOK','Publisher','Licensed')"
deny knowledge "material without a licence"  "INSERT INTO material (id,curriculum_id,title,material_type,source,licence) VALUES (gen_random_uuid(),'$C1','Notes','NOTES','Publisher','  ')"
deny knowledge "unknown material type"       "INSERT INTO material (id,curriculum_id,title,material_type,source,licence) VALUES (gen_random_uuid(),'$C1','Notes','SCROLL','Publisher','Licensed')"
deny knowledge "a new material is not already approved" "DO \$\$BEGIN IF (SELECT approval_status FROM material WHERE id='$M1') <> 'PENDING' THEN RAISE NOTICE 'ok'; ELSE RAISE EXCEPTION 'pending (expected)'; END IF; END\$\$"
ok   knowledge "add file version 1"          "INSERT INTO material_version (id,material_id,version_no,storage_key,original_filename,file_type,size_bytes,sha256) VALUES (gen_random_uuid(),'$M1',1,'0123456789abcdef0123456789abcdef.pdf','book.pdf','PDF',10,'$SHA')"
deny knowledge "same file twice"             "INSERT INTO material_version (id,material_id,version_no,storage_key,original_filename,file_type,size_bytes,sha256) VALUES (gen_random_uuid(),'$M1',2,'1123456789abcdef0123456789abcdef.pdf','copy.pdf','PDF',10,'$SHA')"
deny knowledge "version number reused"       "INSERT INTO material_version (id,material_id,version_no,storage_key,original_filename,file_type,size_bytes,sha256) VALUES (gen_random_uuid(),'$M1',1,'2123456789abcdef0123456789abcdef.pdf','b.pdf','PDF',10,'$(printf 'b%.0s' $(seq 1 64))')"
deny knowledge "storage key from a file name" "INSERT INTO material_version (id,material_id,version_no,storage_key,original_filename,file_type,size_bytes,sha256) VALUES (gen_random_uuid(),'$M1',3,'../../etc/passwd','x','PDF',10,'$(printf 'c%.0s' $(seq 1 64))')"
deny knowledge "empty file"                  "INSERT INTO material_version (id,material_id,version_no,storage_key,original_filename,file_type,size_bytes,sha256) VALUES (gen_random_uuid(),'$M1',4,'3123456789abcdef0123456789abcdef.pdf','e.pdf','PDF',0,'$(printf 'd%.0s' $(seq 1 64))')"

echo "== knowledge: document reading and review"
KV1=$(psql -d knowledge -tAq -c "SELECT id FROM material_version LIMIT 1")
SEC1=73000000-0000-0000-0000-000000000001
ok   knowledge "store a page of text"         "INSERT INTO document_page (version_id,page_no,text,char_count) VALUES ('$KV1',1,'Cells are the units of life',27)"
deny knowledge "page number 0"                "INSERT INTO document_page (version_id,page_no,text,char_count) VALUES ('$KV1',0,'x',1)"
ok   knowledge "add a proposed chapter"       "INSERT INTO document_section (id,version_id,position,level,title,origin,page_from,page_to) VALUES ('$SEC1','$KV1',0,1,'Cell structure','OUTLINE',1,3)"
deny knowledge "level 4"                      "INSERT INTO document_section (id,version_id,position,level,title,origin) VALUES (gen_random_uuid(),'$KV1',1,4,'Too deep','HEADING')"
deny knowledge "pages backwards"              "INSERT INTO document_section (id,version_id,position,level,title,origin,page_from,page_to) VALUES (gen_random_uuid(),'$KV1',1,2,'Backwards','HEADING',5,2)"
deny knowledge "merged without a target"      "UPDATE document_section SET review_status='MERGED' WHERE id='$SEC1'"
deny knowledge "merged into itself"           "UPDATE document_section SET review_status='MERGED', merged_into='$SEC1' WHERE id='$SEC1'"
deny knowledge "approved without a time"      "UPDATE material SET approval_status='APPROVED' WHERE id='$M1'"
ok   knowledge "approved with a time"         "UPDATE material SET approval_status='APPROVED', approved_at=now() WHERE id='$M1'"
deny knowledge "rejected without a reason"    "UPDATE material SET approval_status='REJECTED', approved_at=NULL WHERE id='$M1'"
deny knowledge "warnings must be a list"      "UPDATE material_version SET warnings='{}'::jsonb WHERE id='$KV1'"

echo "== knowledge: AI settings, budgets, usage and search pieces"
AIM=74000000-0000-0000-0000-000000000001
H=$(printf 'a%.0s' $(seq 64))
ok   knowledge "register a free embedding model" "INSERT INTO ai_model (id,provider,model,display_name,for_embedding,free) VALUES ('$AIM','GEMINI','gemini-embedding-001','Gemini',true,true)"
deny knowledge "same model twice"               "INSERT INTO ai_model (id,provider,model,display_name,for_text,free) VALUES (gen_random_uuid(),'GEMINI','gemini-embedding-001','Again',true,true)"
deny knowledge "a model used for nothing"       "INSERT INTO ai_model (id,provider,model,display_name) VALUES (gen_random_uuid(),'OPENAI','x','X')"
deny knowledge "an unknown provider"            "INSERT INTO ai_model (id,provider,model,display_name,for_text) VALUES (gen_random_uuid(),'ACME','x','X',true)"
deny knowledge "a negative price"               "INSERT INTO ai_model (id,provider,model,display_name,for_text,input_price_per_mtok) VALUES (gen_random_uuid(),'OPENAI','y','Y',true,-1)"
ok   knowledge "budgets start at zero"          "DO \$\$ BEGIN IF (SELECT count(*) FROM ai_budget WHERE limit_usd = 0) <> 3 THEN RAISE EXCEPTION 'not zero'; END IF; END \$\$"
deny knowledge "a negative budget"              "UPDATE ai_budget SET limit_usd=-1 WHERE scope='MONTH'"
deny knowledge "same provider for embedding"    "UPDATE ai_task_setting SET allow_same_provider=true WHERE task='EMBEDDING'"
ok   knowledge "choose the embedding model"     "UPDATE ai_task_setting SET model_id='$AIM' WHERE task='EMBEDDING'"
ok   knowledge "record a blocked call"          "INSERT INTO ai_usage (id,task,provider,model,status,error) VALUES (gen_random_uuid(),'GENERATION','OPENAI','gpt','BLOCKED','budget')"
deny knowledge "a negative cost"                "INSERT INTO ai_usage (id,task,provider,model,status,cost_usd) VALUES (gen_random_uuid(),'GENERATION','OPENAI','gpt','SUCCEEDED',-1)"
ok   knowledge "store a search piece"           "INSERT INTO chunk (id,version_id,position,page_from,page_to,text,char_count,content_hash) VALUES (gen_random_uuid(),'$KV1',0,1,1,'Cells are the units of life',27,'$H')"
ok   knowledge "keyword index on a piece"       "DO \$\$ BEGIN IF NOT EXISTS (SELECT 1 FROM chunk WHERE tsv @@ to_tsquery('english','cell')) THEN RAISE EXCEPTION 'no match'; END IF; END \$\$"
deny knowledge "same position twice"            "INSERT INTO chunk (id,version_id,position,page_from,page_to,text,char_count,content_hash) VALUES (gen_random_uuid(),'$KV1',0,1,1,'x',1,'$H')"
deny knowledge "an embedding without a time"    "UPDATE chunk SET embedding=array_fill(0.1, ARRAY[768])::vector WHERE version_id='$KV1'"
ok   knowledge "an embedding of 768 numbers"    "UPDATE chunk SET embedding=array_fill(0.1, ARRAY[768])::vector, embedded_at=now(), embedding_model_id='$AIM' WHERE version_id='$KV1'"
deny knowledge "an embedding of 3 numbers"      "UPDATE chunk SET embedding='[1,2,3]'::vector WHERE version_id='$KV1'"
deny knowledge "a bad content hash"             "UPDATE chunk SET content_hash='abc' WHERE version_id='$KV1'"

echo "== knowledge: knowledge graph"
CUR=$(psql -d knowledge -tAq -c "SELECT curriculum_id FROM material WHERE id='$M1'")
N1=75000000-0000-0000-0000-000000000001
N2=75000000-0000-0000-0000-000000000002
CH=$(psql -d knowledge -tAq -c "SELECT id FROM chunk LIMIT 1")
ok   knowledge "add a chapter node"               "INSERT INTO knowledge_node (id,curriculum_id,kind,name,match_key,status,origin) VALUES ('$N1','$CUR','CHAPTER','Chapter 1 Cells','cells','APPROVED','STRUCTURE')"
ok   knowledge "add a concept node"               "INSERT INTO knowledge_node (id,curriculum_id,kind,name,match_key,origin) VALUES ('$N2','$CUR','CONCEPT','osmosis','osmosis','AI')"
deny knowledge "the same chapter twice"           "INSERT INTO knowledge_node (id,curriculum_id,kind,name,match_key,origin) VALUES (gen_random_uuid(),'$CUR','CHAPTER','1 Cells','cells','MANUAL')"
deny knowledge "an unknown kind"                  "INSERT INTO knowledge_node (id,curriculum_id,kind,name,match_key,origin) VALUES (gen_random_uuid(),'$CUR','PAGE','x','x','MANUAL')"
ok   knowledge "link chapter to concept"          "INSERT INTO knowledge_edge (id,from_id,to_id,relation,origin) VALUES (gen_random_uuid(),'$N1','$N2','COVERS','AI')"
deny knowledge "the same link twice"              "INSERT INTO knowledge_edge (id,from_id,to_id,relation,origin) VALUES (gen_random_uuid(),'$N1','$N2','COVERS','AI')"
deny knowledge "a node linked to itself"          "INSERT INTO knowledge_edge (id,from_id,to_id,relation,origin) VALUES (gen_random_uuid(),'$N1','$N1','RELATED','MANUAL')"
ok   knowledge "evidence for a node"              "INSERT INTO node_source (node_id,chunk_id) VALUES ('$N1','$CH')"
ok   knowledge "a syllabus outcome"               "INSERT INTO syllabus_outcome (id,node_id,code,text) VALUES (gen_random_uuid(),'$N1','1.1','Describe a cell')"
deny knowledge "an empty outcome"                 "INSERT INTO syllabus_outcome (id,node_id,text) VALUES (gen_random_uuid(),'$N1','  ')"
ok   knowledge "a fact citing material"           "INSERT INTO approved_fact (id,node_id,statement,chunk_id,material_id,page_from,page_to) VALUES (gen_random_uuid(),'$N1','Cells are the units of life','$CH','$M1',1,1)"
deny knowledge "a fact without its material"      "INSERT INTO approved_fact (id,node_id,statement,page_from,page_to) VALUES (gen_random_uuid(),'$N1','Cells divide',1,1)"
ok   knowledge "removing a piece keeps the fact"  "DELETE FROM chunk WHERE id='$CH'; DO \$\$ BEGIN IF (SELECT count(*) FROM approved_fact WHERE chunk_id IS NULL) <> 1 THEN RAISE EXCEPTION 'fact lost'; END IF; END \$\$"

echo "== knowledge: past-paper extraction"
PE=76000000-0000-0000-0000-000000000001
ok   knowledge "start an extraction"             "INSERT INTO paper_extraction (id,paper_version_id,method,subject,module,source_label) VALUES ('$PE','$KV1','RULES','Science','Topics','O/L 2024 Paper I')"
deny knowledge "an unknown method"               "INSERT INTO paper_extraction (id,paper_version_id,method,subject,module,source_label) VALUES (gen_random_uuid(),'$KV1','GUESS','S','T','L')"
ok   knowledge "a question with its answer"      "INSERT INTO extracted_question (id,extraction_id,number,page_from,page_to,question,options,correct,answer_source,found_by) VALUES (gen_random_uuid(),'$PE',1,1,1,'Which gas?','[\"a\",\"b\",\"c\",\"d\"]','B','MARK_SCHEME','RULES')"
deny knowledge "the same number twice"           "INSERT INTO extracted_question (id,extraction_id,number,page_from,page_to,question,found_by) VALUES (gen_random_uuid(),'$PE',1,1,1,'Again?','RULES')"
deny knowledge "an answer without its source"    "INSERT INTO extracted_question (id,extraction_id,number,page_from,page_to,question,correct,found_by) VALUES (gen_random_uuid(),'$PE',2,1,1,'Q?','A','AI')"
deny knowledge "an answer from AI"               "INSERT INTO extracted_question (id,extraction_id,number,page_from,page_to,question,correct,answer_source,found_by) VALUES (gen_random_uuid(),'$PE',2,1,1,'Q?','A','AI','AI')"
deny knowledge "a badly written answer"          "INSERT INTO extracted_question (id,extraction_id,number,page_from,page_to,question,correct,answer_source,found_by) VALUES (gen_random_uuid(),'$PE',2,1,1,'Q?','A and C','ADMIN','ADMIN')"
deny knowledge "six options"                     "INSERT INTO extracted_question (id,extraction_id,number,page_from,page_to,question,options,found_by) VALUES (gen_random_uuid(),'$PE',3,1,1,'Q?','[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\"]','RULES')"
deny knowledge "ten minutes is too long"         "INSERT INTO extracted_question (id,extraction_id,number,page_from,page_to,question,seconds,found_by) VALUES (gen_random_uuid(),'$PE',4,1,1,'Q?',601,'RULES')"

echo "== knowledge: AI question writing (Temporary AI Bank)"
GR=77000000-0000-0000-0000-000000000001
QH=$(printf 'a%.0s' $(seq 64))
QH2=$(printf 'b%.0s' $(seq 64))
EV='[{"id":"E1","chunkId":"'$KV1'","materialId":"'$M1'","title":"Coursebook","pageFrom":1,"pageTo":1}]'
ok   knowledge "ask for new questions"           "INSERT INTO generation_request (id,curriculum_id,node_id,mode,count,difficulty,subject,module,topic) VALUES ('$GR','$CUR','$N1','NEW',10,'MIXED','Biology','Topics','Cells')"
deny knowledge "new questions with a seed"       "INSERT INTO generation_request (id,curriculum_id,node_id,mode,seed,count,difficulty,subject,module,topic) VALUES (gen_random_uuid(),'$CUR','$N1','NEW','{}',10,'MIXED','B','T','C')"
deny knowledge "variations without a seed"       "INSERT INTO generation_request (id,curriculum_id,node_id,mode,count,difficulty,subject,module,topic) VALUES (gen_random_uuid(),'$CUR','$N1','VARIATION',10,'MIXED','B','T','C')"
deny knowledge "more than 50 at once"            "INSERT INTO generation_request (id,curriculum_id,node_id,mode,count,difficulty,subject,module,topic) VALUES (gen_random_uuid(),'$CUR','$N1','NEW',51,'MIXED','B','T','C')"
ok   knowledge "a draft citing its evidence"     "INSERT INTO generated_question (id,request_id,curriculum_id,position,question,options,correct,explanation,difficulty,evidence,content_hash) VALUES (gen_random_uuid(),'$GR','$CUR',0,'Which organelle?','[\"a\",\"b\",\"c\",\"d\"]','B','Because.','SIMPLE','$EV','$QH')"
deny knowledge "a draft citing nothing"          "INSERT INTO generated_question (id,request_id,curriculum_id,position,question,options,correct,explanation,difficulty,evidence,content_hash) VALUES (gen_random_uuid(),'$GR','$CUR',1,'Q?','[\"a\",\"b\",\"c\",\"d\"]','A','E.','SIMPLE','[]','$QH2')"
deny knowledge "the same question twice"         "INSERT INTO generated_question (id,request_id,curriculum_id,position,question,options,correct,explanation,difficulty,evidence,content_hash) VALUES (gen_random_uuid(),'$GR','$CUR',1,'Which organelle?','[\"a\",\"b\",\"c\",\"d\"]','B','E.','SIMPLE','$EV','$QH')"
deny knowledge "three options"                   "INSERT INTO generated_question (id,request_id,curriculum_id,position,question,options,correct,explanation,difficulty,evidence,content_hash) VALUES (gen_random_uuid(),'$GR','$CUR',1,'Q?','[\"a\",\"b\",\"c\"]','A','E.','SIMPLE','$EV','$QH2')"
deny knowledge "two answers"                     "INSERT INTO generated_question (id,request_id,curriculum_id,position,question,options,correct,explanation,difficulty,evidence,content_hash) VALUES (gen_random_uuid(),'$GR','$CUR',1,'Q?','[\"a\",\"b\",\"c\",\"d\"]','AB','E.','SIMPLE','$EV','$QH2')"
deny knowledge "approved straight from AI"       "INSERT INTO generated_question (id,request_id,curriculum_id,position,question,options,correct,explanation,difficulty,evidence,content_hash,status) VALUES (gen_random_uuid(),'$GR','$CUR',1,'Q?','[\"a\",\"b\",\"c\",\"d\"]','A','E.','SIMPLE','$EV','$QH2','APPROVED')"

echo "== knowledge: independent answer checks"
GQ=77000000-0000-0000-0000-000000000002
VR="INSERT INTO validation_report (id,question_id,request_id,model_name,provider,same_provider,prompt_version,status,proposed_answer,checker_answer,agrees,quote_found)"
ok   knowledge "a draft to check"                "INSERT INTO generated_question (id,request_id,curriculum_id,position,question,options,correct,explanation,difficulty,evidence,content_hash) VALUES ('$GQ','$GR','$CUR',5,'Which gas?','[\"a\",\"b\",\"c\",\"d\"]','B','E.','SIMPLE','$EV','$QH2')"
ok   knowledge "a clean pass"                    "$VR VALUES (gen_random_uuid(),'$GQ','$GR','GPT','OPENAI',false,'check-mcq-v1','PASS','B','B',true,true)"
ok   knowledge "a disagreement for a person"     "$VR VALUES (gen_random_uuid(),'$GQ','$GR','GPT','OPENAI',false,'check-mcq-v1','NEEDS_REVIEW','B','A',false,false)"
deny knowledge "a pass when the answers differ"  "$VR VALUES (gen_random_uuid(),'$GQ','$GR','GPT','OPENAI',false,'check-mcq-v1','PASS_WITH_WARNINGS','B','A',false,false)"
deny knowledge "agreeing is never the AI's say"  "$VR VALUES (gen_random_uuid(),'$GQ','$GR','GPT','OPENAI',false,'check-mcq-v1','NEEDS_REVIEW','B','A',true,false)"
deny knowledge "a clean pass without proof"      "$VR VALUES (gen_random_uuid(),'$GQ','$GR','GPT','OPENAI',false,'check-mcq-v1','PASS','B','B',true,false)"
deny knowledge "an unknown status"               "$VR VALUES (gen_random_uuid(),'$GQ','$GR','GPT','OPENAI',false,'check-mcq-v1','APPROVED','B','B',true,true)"
ok   knowledge "no answer is not enough evidence" "$VR VALUES (gen_random_uuid(),'$GQ','$GR','GPT','OPENAI',false,'check-mcq-v1','INSUFFICIENT_EVIDENCE','B',NULL,false,false)"
deny knowledge "an admin answer without a time"  "UPDATE generated_question SET answer_source='ADMIN' WHERE id='$GQ'"
ok   knowledge "an admin settles the answer"     "UPDATE generated_question SET answer_source='ADMIN', answer_decided_at=now(), correct='A' WHERE id='$GQ'"
deny knowledge "an unknown checking status"      "UPDATE generation_request SET check_status='DONE' WHERE id='$GR'"
ok   knowledge "deleting a request removes its drafts" "DELETE FROM generation_request WHERE id='$GR'; DO \$\$ BEGIN IF EXISTS (SELECT 1 FROM generated_question) OR EXISTS (SELECT 1 FROM validation_report) THEN RAISE EXCEPTION 'left behind'; END IF; END \$\$"

echo "== knowledge: exam categories"
CATID=78000000-0000-0000-0000-000000000001
ok   knowledge "a curriculum in a category"      "UPDATE curriculum SET category_id='$CATID' WHERE id='$CUR'"
ok   knowledge "a category's own models and notes" "INSERT INTO category_setting (category_id,generation_model_id,writer_instructions,guidance) VALUES ('$CATID','$AIM','Use Cambridge command words.','Upload the syllabus first.')"
deny knowledge "the same category twice"         "INSERT INTO category_setting (category_id) VALUES ('$CATID')"
deny knowledge "the writer checking itself"      "UPDATE category_setting SET validation_model_id=generation_model_id WHERE category_id='$CATID'"
deny knowledge "a note that is too long"         "UPDATE category_setting SET writer_instructions=repeat('x',2001) WHERE category_id='$CATID'"
ok   knowledge "removing a model falls back to the site" "DELETE FROM ai_usage WHERE model_id='$AIM'; UPDATE chunk SET embedding_model_id=NULL WHERE embedding_model_id='$AIM'; UPDATE ai_task_setting SET model_id=NULL WHERE model_id='$AIM'; DELETE FROM ai_model WHERE id='$AIM'; DO \$\$ BEGIN IF (SELECT generation_model_id FROM category_setting WHERE category_id='$CATID') IS NOT NULL THEN RAISE EXCEPTION 'still set'; END IF; END \$\$"

echo "== knowledge: sending drafts to the question bank"
GR2=79000000-0000-0000-0000-000000000001; GQ2=79000000-0000-0000-0000-000000000002
ok   knowledge "a request with a draft"          "INSERT INTO generation_request (id,curriculum_id,node_id,mode,count,difficulty,subject,module,topic) VALUES ('$GR2','$CUR','$N1','NEW',10,'MIXED','Biology','Topics','Cells'); INSERT INTO generated_question (id,request_id,curriculum_id,position,question,options,correct,explanation,difficulty,evidence,content_hash) VALUES ('$GQ2','$GR2','$CUR',1,'Which gas?','[\"a\",\"b\",\"c\",\"d\"]','B','E.','SIMPLE','$EV','$QH2')"
deny knowledge "sent without the bank question"  "UPDATE generated_question SET status='SENT' WHERE id='$GQ2'"
deny knowledge "a bank that doesn't exist"       "UPDATE generated_question SET status='SENT', sent_question_id=gen_random_uuid(), sent_bank='PUBLIC', sent_at=now() WHERE id='$GQ2'"
deny knowledge "an unknown draft status"         "UPDATE generated_question SET status='PUBLISHED' WHERE id='$GQ2'"
ok   knowledge "sent to the Free Public bank"    "UPDATE generated_question SET status='SENT', sent_question_id=gen_random_uuid(), sent_bank='TRIAL', sent_by='$U1', sent_at=now() WHERE id='$GQ2'"
deny knowledge "bank details without being sent" "UPDATE generated_question SET status='DRAFT' WHERE id='$GQ2'"

echo; echo "Result: $pass passed, $fail failed"; [ "$fail" -eq 0 ]
