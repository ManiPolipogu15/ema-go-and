# EmaGo for GitHub Codespaces

This is the v1.5 native Android source. It supports Android 9 and newer and targets Android 16. It connects to the existing EmaGo API and Supabase project using the same public client configuration as the deployed browser app.

## One-time setup

1. Create a separate **private** GitHub repository such as `ema-go-android`. Initialize it with a README so there is a default branch.
2. On that repo, open **Code → Codespaces → Create codespace**. In the Codespaces Explorer, right-click the repository root and select **Upload**. Upload `EmaGo_Android_Codespaces.zip`.
3. In the Codespaces terminal, extract it and commit the project.

   ```bash
   unzip -o EmaGo_Android_Codespaces.zip
   git add .github .gitignore app settings.gradle README.md
   git commit -m "Add EmaGo native Android project"
   git push
   ```

The extraction replaces the initial README in the new Android repository. Use a separate repo to avoid overwriting files in the existing web repository.

## Edit, build and test

Edit the Java and resource files in the browser. Commit and push related changes together. Open **Actions → Build EmaGo test APK** and choose the latest run. Under **Artifacts**, download **EmaGo-Android-Test** and extract the APK.

Upload the APK to BrowserStack App Live. Use two test accounts to check requests, chat and fare agreement on two devices if your plan supports Multi-Device Testing. Repeat a single test pass for each batch of changes.

GitHub builds use the runner's debug signing key. A fresh build can have a different signature from the earlier APKs, so use a fresh cloud-device session. This workflow produces a test APK. It does not sign a Play Store release or change Render.

Optional repository Actions variables `SUPABASE_URL`, `SUPABASE_ANON_KEY`, and `EMA_API_URL` override the public defaults for a separate test backend. The Supabase client key must be public and scoped by the project's access rules.
