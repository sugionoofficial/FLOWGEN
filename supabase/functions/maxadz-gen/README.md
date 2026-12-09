# MaxAdz generation function

`index.ts` is the maintained source for the **maxadz-gen** edge function.
The app still calls `maxadz`; its shim forwards `submit`, `estimate`, `status`
and `records` here. Do not deploy the archived monolith over the shim or the
other provider functions.

## Duration regression

The old deployed function collected only `durationRange.min/max` and SKU
endpoints, then selected the nearest endpoint. For MaxFlash Ultra, `[3, 15]`
turned an input of **10 into 15**, causing the non-VIP provider rejection.
The points calculator accepted both values, so a valid-looking estimate did
not prove that the submit payload was correct.

`../_shared/maxadz-params.ts` now supplies the same payload builder to both
estimate and submit. It preserves continuous ranges, honours the app's manual
model policies, defaults missing video duration to 10, and never allows an
outgoing duration above 10. This guard also runs if `/creation/options` fails.
A model with no supported duration within the account limit fails closed.
FLOWGEN's subscription tier does not change the upstream account's VIP status.

## Test and build

With Node.js 22:

```sh
node --experimental-strip-types --test supabase/functions/_shared/maxadz-params.test.ts supabase/functions/maxadz-gen/index.test.ts
bash tools/build-maxadz-gen.sh
MAXADZ_GEN_BUNDLE="$PWD/.cache/maxadz-gen.mjs" node --experimental-strip-types --test supabase/functions/maxadz-gen/index.test.ts
```

The tests mock **all network requests**, including submit. They check the
outgoing payload, options-outage fallback, templates, images, auth/subscription
guards, references, status and records. Never submit a paid production video
just to run these regression tests.

Deploy the **entire** generated `.cache/maxadz-gen.mjs` body to `maxadz-gen`,
retaining its existing `verify_jwt=false` setting (the handler validates the
user JWT itself). The build enforces a 15,000-byte limit for the management
connector. Bundles and credentials must not be committed.

For a no-cost deployment smoke check, send an unauthenticated POST to the
function. Expect HTTP 401, `Login diperlukan.`, and the response header
`X-Flowgen-MaxAdz-Revision: duration-v2`. This checks startup/revision without
contacting MaxAdz. Test the shim's unauthenticated route too. Do not expose a
public diagnostic endpoint or bypass authentication for a live test.
