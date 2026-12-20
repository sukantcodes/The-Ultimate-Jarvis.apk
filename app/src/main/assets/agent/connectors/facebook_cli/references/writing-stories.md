# Writing Facebook stories

## Create a photo Story

```sh
/opt/hatch/bin/facebook-cli story create --file '<absolute path to the selected photo>'
```

- `story create` is used to upload a photo story to a user's facebook profile. The approval shows the photo, acting account and native Story audience.

- `story create` posts a photo only (no caption/text) to the current audience. Run it directly for plain photos. If a caption or different audience is requested, state these limits to user and confirm before running.

- Use the selected photo's actual path. When the user asks to generate and publish an image, use `media.generate_image`'s returned path.

- Only PNG and JPG files are supported for stories. If the user shares an unsupported attachment, explain which formats are available and ask for clarification.

- Files should not be converted without the explicit request of a user.

- For an explicit request to publish to both the personal feed and Story, use [Writing posts](/opt/hatch/connectors/facebook_cli/references/writing-posts.md) with `post create --share-to-story on` and its normal audience and sharing checks.


### Checking story audience

```sh
/opt/hatch/bin/facebook-cli story audiences
```

- `story audiences` is useful to inspect the current user's audience settings.

- `audiences` will not change the user's visibility settings, and is useful when discovering whether the user's requested settings differ from their default
