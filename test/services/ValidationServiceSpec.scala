/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package services

import base.BaseSpec
import ch.qos.logback.classic.Level
import models.existing_trust.ExistingCheckRequest
import models.{Assets, Registration}
import org.scalatest.{Assertion, EitherValues}
import play.api.Logger
import uk.gov.hmrc.play.bootstrap.tools.LogCapturing
import utils.{DataExamples, JsonUtils}

class ValidationServiceSpec extends BaseSpec with DataExamples with EitherValues with LogCapturing {

  private lazy val validationService: ValidationService = new ValidationService()
  val validationLogger: Logger                          = Logger(classOf[Validator])

  private lazy val trustValidator: Validator =
    validationService.get("/resources/schemas/5MLD/trusts-api-registration-schema-1.4.2.json")

  private lazy val variationValidator: Validator =
    validationService.get("/resources/schemas/5MLD/variations-api-schema-4.8.1.json")

  "a validator " should {
    "return an empty list of errors when " when {
      "Json having all required fields" in {
        val jsonString = JsonUtils.getJsonFromFile("valid-trusts-registration-api.json")

        trustValidator.validate[Registration](jsonString)         must not be Symbol("left")
        trustValidator.validate[Registration](jsonString).value mustBe a[Registration]
      }

      "Json having trust with organisation trustees" in {
        val jsonString = JsonUtils.getJsonFromFile("valid-trusts-org-trustees.json")

        trustValidator.validate[Registration](jsonString)         must not be Symbol("left")
        trustValidator.validate[Registration](jsonString).value mustBe a[Registration]
      }
    }

    "return registration domain" when {
      "valid json having large type beneficiary with 5 description" in {
        val jsonString   = JsonUtils.getJsonFromFile("valid-trusts-registration-api.json")
        val registration = trustValidator.validate[Registration](jsonString).value
        registration.trust.entities.beneficiary.large.get.map { largeBeneficiary =>
          largeBeneficiary.description      mustBe "Description"
          largeBeneficiary.description1.get mustBe "Description1"
          largeBeneficiary.description2.get mustBe "Description2"
          largeBeneficiary.description3.get mustBe "Description3"
          largeBeneficiary.description4.get mustBe "Description4"
        }
      }

      "valid json having large type beneficiary with 1 required description " in {
        val jsonString   = JsonUtils.getJsonFromFile("valid-trusts-org-trustees.json")
        val registration = trustValidator.validate[Registration](jsonString).value
        registration.trust.entities.beneficiary.large.get.map { largeBeneficiary =>
          largeBeneficiary.description  mustBe "Description"
          largeBeneficiary.description1 mustBe None
          largeBeneficiary.description2 mustBe None
          largeBeneficiary.description3 mustBe None
          largeBeneficiary.description4 mustBe None

        }
      }

      "valid json having asset value of 12 digits. " in {

        implicit class LongDigitCounter(value: Long) {
          def mustHave12Digits: Assertion =
            assert(value >= 1e11.toLong && value < 1e12.toLong)
        }

        val jsonString   = JsonUtils.getJsonFromFile("valid-trusts-registration-api.json")
        val registration = trustValidator.validate[Registration](jsonString).value

        val assets: Assets = registration.trust.assets.get

        assets.monetary.get.map(_.assetMonetaryAmount.mustHave12Digits)
        assets.propertyOrLand.get.map(_.valueFull.mustHave12Digits)
        assets.shares.get.map(_.value.mustHave12Digits)
        assets.other.get.map(_.value.mustHave12Digits)
      }

      "individual trustees has no identification" in {
        val jsonString = JsonUtils.getJsonFromFile("trusts-without-trustees-identification.json")
        trustValidator.validate[Registration](jsonString) mustBe Symbol("right")
      }

      "natural people identification is not provided." in {
        val jsonString = JsonUtils.getJsonFromFile("valid-trusts-deed-of-variation-01.json")
        trustValidator.validate[Registration](jsonString) mustBe Symbol("right")
      }
    }

    "return a list of validation errors " when {
      "json document is invalid" in {
        val jsonString = JsonUtils.getJsonFromFile("invalid-payload-trusts-registration.json")
        trustValidator.validate[Registration](jsonString) mustBe Symbol("left")
      }

      "json document is valid but failed to match with Domain" in {
        val jsonString = JsonUtils.getJsonFromFile("valid-trusts-registration-api.json")
        trustValidator.validate[ExistingCheckRequest](jsonString) mustBe Symbol("left")
      }

      "date of birth of trustee is before 1500/01/01" in {
        val jsonString = JsonUtils.getJsonFromFile("trustees-invalid-dob.json")
        val errorList  = trustValidator
          .validate[Registration](jsonString)
          .swap
          .value
          .filter(_.location == "/trust/entities/trustees/0/trusteeInd/dateOfBirth")

        errorList.size mustBe 1
      }

      "no beneficiary is provided" in {
        val errorList = trustValidator
          .validate[Registration](trustWithoutBeneficiary)
          .swap
          .value
          .filter(_.message == "required property 'beneficiary' not found")
        errorList.size mustBe 1
      }

      "date of birth of individual beneficiary is before 1500/01/01" in {
        val jsonString = trustWithValues(indBenficiaryDob = "1499-12-31")
        val errorList  = trustValidator
          .validate[Registration](jsonString)
          .swap
          .value
          .filter(_.location == "/trust/entities/beneficiary/individualDetails/0/dateOfBirth")
        errorList.size mustBe 1
      }

      "no description provided for large type beneficiary" in {
        val jsonString = JsonUtils.getJsonFromFile("trust-without-large-ben-description.json")
        val errorList  = trustValidator
          .validate[Registration](jsonString)
          .swap
          .value
          .filter(_.location == "/trust/entities/beneficiary/large/0")
        errorList.size mustBe 1
      }

    }

    "allow a submission with no assets for non-taxable" in {
      val errorList = trustValidator.validate[Registration](trustWithoutAssets)

      errorList must be(Symbol("right"))
    }

    "return a list of validation errors for trusts " when {

      "json request is valid but failed in business rules for trust start date, efrbs start date " in {
        val jsonString = JsonUtils.getJsonFromFile("trust-business-validation-fail.json")
        val errors     = trustValidator.validate[Registration](jsonString).swap.value

        errors.map(_.message) mustBe List(
          "Trusts start date must be today or in the past.",
          "Trusts efrbs start date can be provided for Employment Related trust only.",
          "Trusts efrbs start date must be today or in the past.",
          "NINO is already used for another individual trustee.",
          "NINO is already used for another individual trustee.",
          "Utr is already used for another business trustee.",
          "Business trustee utr is same as trust utr.",
          "Business trustee utr is same as trust utr."
        )
      }

      "individual trustees has same NINO " in {
        val jsonString = JsonUtils.getJsonFromFile("trust-business-validation-fail.json")
        val errorList  = trustValidator
          .validate[Registration](jsonString)
          .swap
          .value
          .filter(_.message == "NINO is already used for another individual trustee.")
        errorList.size mustBe 2
      }

      "business trustees has same utr " in {
        val jsonString = JsonUtils.getJsonFromFile("trust-business-validation-fail.json")
        val errorList  = trustValidator
          .validate[Registration](jsonString)
          .swap
          .value
          .filter(_.message == "Utr is already used for another business trustee.")
        errorList.size mustBe 1
      }

      "business trustees has same utr as trust utr" in {
        val jsonString = JsonUtils.getJsonFromFile("trust-business-validation-fail.json")
        val errorList  = trustValidator
          .validate[Registration](jsonString)
          .swap
          .value
          .filter(_.message == "Business trustee utr is same as trust utr.")
        errorList.size mustBe 2
      }

    }
  }

  "variation validator " should {
    "log the validation errors" when {
      "for an invalid variation JSON" in {
        val jsonString         = JsonUtils.getJsonFromFile("invalid-trusts-variations-api.json")
        val expectedLogMessage =
          "[Validator][validateVariation] unable to validate to schema for variation payload, sending to the backend"
        withCaptureOfLoggingFrom(validationLogger) { captureEvents =>
          variationValidator.validateVariation(jsonString)
          assert(
            captureEvents.exists(event =>
              event.getLevel == Level.ERROR && event.getFormattedMessage.contains(expectedLogMessage)
            )
          )
        }
      }
    }

    "not log any validation errors" when {
      "variation JSON has all required fields and is valid" in {
        val jsonString = JsonUtils.getJsonFromFile("valid-trusts-variations-api-5mld-taxable.json")
        withCaptureOfLoggingFrom(validationLogger) { captureEvents =>
          variationValidator.validateVariation(jsonString)
          captureEvents.exists(event => event.getLevel == Level.ERROR) mustBe false
        }
      }
    }

  }

}
