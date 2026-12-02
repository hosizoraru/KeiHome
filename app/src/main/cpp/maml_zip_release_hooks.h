// SPDX-License-Identifier: Apache-2.0
#pragma once
void InstallMamlZipRelease();
// Only the existing process-authenticated launcher policy worker calls these.
void PrepareMamlZipReleaseWorker();
bool EnsureMamlZipReleaseWorkerStarted();
