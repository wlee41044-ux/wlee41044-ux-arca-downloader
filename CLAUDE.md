# 작업 규칙

- 기능의 기준은 **SPEC.md**. 작업 전에 SPEC.md를 읽고, 기능을 추가·변경하면 SPEC.md도 함께 고친다.
- 사용자 요구사항에 없던 세부를 정하면 SPEC.md의 "구현 결정 사항"에 적는다.
- 업데이트 호환성 (SPEC.md 3장): 서명 키·applicationId·DataStore 키 이름은 바꾸지 않는다.
  DB를 바꾸면 version을 올리고 Migration + `app/schemas` JSON + MigrationTest를 함께 커밋한다.
- UI 문구와 README는 한국어.
- 작업 단위마다 커밋하고, GitHub Actions 빌드 성공까지 확인한다.
