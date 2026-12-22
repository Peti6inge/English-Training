# Scripts utilitaires

## Synchronisation Google Drive — Notes vocales

1. Ouvrez [Google Apps Script](https://script.google.com/) → **Nouveau projet**.
2. Collez le contenu de `google-drive-notes-sync.gs`.
3. (Optionnel) **Paramètres du projet** → **Propriétés du script** → ajoutez `NOTES_SYNC_SECRET` avec une valeur secrète ; transmettez la même valeur depuis l'app si vous étendez l'appel natif.
4. **Déployer** → **Nouveau déploiement** → type **Application web**.
   - Exécuter en : **Moi**
   - Qui a accès : **Toute personne** (ou « Toute personne disposant du lien »)
5. Copiez l'URL se terminant par `/exec` dans l'app (**Notes vocales** → champ Google Drive).

Chaque note envoie un POST JSON (`wavBase64`, `transcript`, métadonnées). Le script crée ou réutilise le dossier Drive **`English Training - Notes vocales`** et y enregistre `.wav`, `.txt` et `.json`.

## Sherpa ONNX (Android)

Pour compiler l'APK localement, placez `sherpa-onnx-2.0.4.aar` via :

```bash
./android-app/scripts/fetch-sherpa-aar.sh
```

Les modèles ASR (~88 Mo) sont téléchargés **sur l'appareil** au premier usage (pas dans l'APK).